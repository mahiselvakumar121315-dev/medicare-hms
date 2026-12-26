-- ============================================================================
-- MediCare – DocSlot v3 Non-Destructive MySQL 8.0 Migration Script
-- Upgrades an existing medicare_db without deleting existing project data.
-- Adds: RECEPTIONIST role, Live Doctor Availability, QR Smart Check-in,
--       Smart Waiting Time Predictor, Smart Queue Delay Compensation,
--       Secure Video Consultation & Digital Prescriptions.
-- ============================================================================

USE medicare_db;

DROP PROCEDURE IF EXISTS mc_add_col_if_missing;
DELIMITER $$
CREATE PROCEDURE mc_add_col_if_missing(
    IN tbl VARCHAR(64),
    IN col VARCHAR(64),
    IN def VARCHAR(512)
)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = tbl AND column_name = col
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE ', tbl, ' ADD COLUMN ', col, ' ', def);
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$
DELIMITER ;

-- 1. Support RECEPTIONIST role on users
ALTER TABLE users
    MODIFY COLUMN role ENUM('ADMIN', 'DOCTOR', 'PATIENT', 'DONOR', 'RECEPTIONIST') NOT NULL;

-- 2. Extend doctors for live availability & video consultation capability
CALL mc_add_col_if_missing('doctors', 'supports_in_person', 'BOOLEAN NOT NULL DEFAULT TRUE');
CALL mc_add_col_if_missing('doctors', 'supports_video', 'BOOLEAN NOT NULL DEFAULT TRUE');
CALL mc_add_col_if_missing('doctors', 'live_status', "ENUM('AVAILABLE','BUSY','DELAYED','ON_BREAK','ON_LEAVE','OFFLINE') NOT NULL DEFAULT 'AVAILABLE'");
CALL mc_add_col_if_missing('doctors', 'delay_minutes', 'INT NOT NULL DEFAULT 0');
CALL mc_add_col_if_missing('doctors', 'status_note', 'VARCHAR(255) NULL');
CALL mc_add_col_if_missing('doctors', 'status_updated_at', 'TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP');
CALL mc_add_col_if_missing('doctors', 'default_consult_minutes', 'INT NOT NULL DEFAULT 15');

-- 3. Extend appointments for consultation_type, CHECKED_IN status & actual consultation timestamps
CALL mc_add_col_if_missing('appointments', 'consultation_type', "ENUM('IN_PERSON','VIDEO') NOT NULL DEFAULT 'IN_PERSON'");
CALL mc_add_col_if_missing('appointments', 'checked_in_at', 'TIMESTAMP NULL DEFAULT NULL');
CALL mc_add_col_if_missing('appointments', 'consultation_started_at', 'TIMESTAMP NULL DEFAULT NULL');
CALL mc_add_col_if_missing('appointments', 'consultation_ended_at', 'TIMESTAMP NULL DEFAULT NULL');

ALTER TABLE appointments
    MODIFY COLUMN status ENUM('PENDING','BOOKED','CONFIRMED','CHECKED_IN','WAITING','IN_CONSULTATION','COMPLETED','CANCELLED','NO_SHOW') NOT NULL DEFAULT 'CONFIRMED';

ALTER TABLE appointments
    MODIFY COLUMN active_slot_guard VARCHAR(64) GENERATED ALWAYS AS (
        CASE
            WHEN status IN ('PENDING','BOOKED','CONFIRMED','CHECKED_IN','WAITING','IN_CONSULTATION')
            THEN CONCAT(doctor_id, '_', appointment_date, '_', time_slot)
            ELSE NULL
        END
    ) VIRTUAL;

ALTER TABLE queue_tokens
    MODIFY COLUMN queue_status ENUM('WAITING','CHECKED_IN','IN_CONSULTATION','COMPLETED','CANCELLED','NO_SHOW') NOT NULL DEFAULT 'WAITING';

-- 4. Feature 3: Timestamped Doctor Live Status Audit History
CREATE TABLE IF NOT EXISTS doctor_status (
    status_log_id INT AUTO_INCREMENT PRIMARY KEY,
    doctor_id INT NOT NULL,
    previous_status ENUM('AVAILABLE','BUSY','DELAYED','ON_BREAK','ON_LEAVE','OFFLINE') NULL,
    new_status ENUM('AVAILABLE','BUSY','DELAYED','ON_BREAK','ON_LEAVE','OFFLINE') NOT NULL,
    delay_minutes INT NOT NULL DEFAULT 0,
    note VARCHAR(255) NULL,
    updated_by_user_id INT NULL,
    is_admin_override BOOLEAN NOT NULL DEFAULT FALSE,
    changed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_docstat_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_docstat_user FOREIGN KEY (updated_by_user_id) REFERENCES users(user_id) ON DELETE SET NULL,
    INDEX idx_docstat_doc_time (doctor_id, changed_at)
) ENGINE=InnoDB;

-- 5. Feature 3: Admin-Managed Doctor Date Schedules, Breaks & Leave
CREATE TABLE IF NOT EXISTS doctor_schedule (
    schedule_id INT AUTO_INCREMENT PRIMARY KEY,
    doctor_id INT NOT NULL,
    schedule_date DATE NOT NULL,
    start_time TIME NULL,
    end_time TIME NULL,
    break_start TIME NULL,
    break_end TIME NULL,
    schedule_type ENUM('REGULAR','LEAVE','SPECIAL_HOURS') NOT NULL DEFAULT 'REGULAR',
    note VARCHAR(255) NULL,
    created_by_user_id INT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_docsched_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_docsched_user FOREIGN KEY (created_by_user_id) REFERENCES users(user_id) ON DELETE SET NULL,
    UNIQUE KEY uq_doc_sched_date (doctor_id, schedule_date)
) ENGINE=InnoDB;

-- 6. Feature 2: QR Smart Check-in (Cryptographic SHA-256 hash only)
CREATE TABLE IF NOT EXISTS appointment_qr (
    qr_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NOT NULL UNIQUE,
    qr_token_hash VARCHAR(128) NOT NULL UNIQUE,
    expires_at TIMESTAMP NOT NULL,
    is_used BOOLEAN NOT NULL DEFAULT FALSE,
    used_at TIMESTAMP NULL DEFAULT NULL,
    checked_in_by_user_id INT NULL,
    checkin_method ENUM('QR_SCAN','MANUAL_FALLBACK') NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_qr_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_qr_user FOREIGN KEY (checked_in_by_user_id) REFERENCES users(user_id) ON DELETE SET NULL,
    INDEX idx_qr_hash (qr_token_hash)
) ENGINE=InnoDB;

-- 7. Feature 1: Smart Waiting Time Predictor Snapshots
CREATE TABLE IF NOT EXISTS queue_tracking (
    tracking_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NOT NULL,
    doctor_id INT NOT NULL,
    estimated_wait_minutes INT NULL,
    patients_ahead INT NOT NULL DEFAULT 0,
    doctor_status_snapshot VARCHAR(32) NOT NULL,
    predictor_status ENUM('READY','UNAVAILABLE') NOT NULL DEFAULT 'READY',
    formula_summary VARCHAR(255) NULL,
    calculated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_qttrack_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_qttrack_doc FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    INDEX idx_qttrack_appt (appointment_id, calculated_at)
) ENGINE=InnoDB;

-- 8. Feature 1: Historical Consultation Duration Logs
CREATE TABLE IF NOT EXISTS consultation_logs (
    log_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NOT NULL UNIQUE,
    doctor_id INT NOT NULL,
    patient_id INT NOT NULL,
    actual_duration_minutes INT NOT NULL,
    notes TEXT NULL,
    started_at TIMESTAMP NULL,
    ended_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_clogs_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_clogs_doc FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_clogs_pat FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    INDEX idx_clogs_doc (doctor_id, created_at)
) ENGINE=InnoDB;

-- 9. Feature 4: Admin-Configurable Delay Compensation Policy & Audit Ledger
CREATE TABLE IF NOT EXISTS delay_compensation_policy (
    policy_id INT PRIMARY KEY DEFAULT 1,
    is_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    delay_threshold_minutes INT NOT NULL DEFAULT 30,
    compensation_amount DECIMAL(10,2) NOT NULL DEFAULT 50.00,
    compensation_type VARCHAR(40) NOT NULL DEFAULT 'SERVICE_CREDIT',
    max_per_appointment INT NOT NULL DEFAULT 1,
    updated_by_user_id INT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB;

INSERT IGNORE INTO delay_compensation_policy (policy_id, is_enabled, delay_threshold_minutes, compensation_amount, compensation_type, max_per_appointment)
VALUES (1, TRUE, 30, 50.00, 'SERVICE_CREDIT', 1);

CREATE TABLE IF NOT EXISTS delay_compensation (
    compensation_id INT AUTO_INCREMENT PRIMARY KEY,
    compensation_code VARCHAR(32) NOT NULL UNIQUE,
    appointment_id INT NOT NULL UNIQUE,
    patient_id INT NOT NULL,
    doctor_id INT NOT NULL,
    scheduled_time DATETIME NOT NULL,
    checkin_time DATETIME NULL,
    actual_start_time DATETIME NULL,
    verified_delay_minutes INT NOT NULL DEFAULT 0,
    threshold_minutes INT NOT NULL DEFAULT 30,
    benefit_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    benefit_type VARCHAR(40) NOT NULL DEFAULT 'SERVICE_CREDIT',
    status ENUM('ISSUED','REJECTED') NOT NULL,
    decision_reason VARCHAR(255) NOT NULL,
    evaluated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dc_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_dc_pat FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_dc_doc FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    INDEX idx_dc_pat (patient_id, status)
) ENGINE=InnoDB;

-- 10. Notification Delivery Audit Logs
CREATE TABLE IF NOT EXISTS notification_logs (
    log_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    notification_id INT NULL,
    channel VARCHAR(30) NOT NULL DEFAULT 'IN_APP',
    event_type VARCHAR(50) NOT NULL,
    summary VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_nlog_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX idx_nlog_user (user_id, created_at)
) ENGINE=InnoDB;

-- 11. Feature 5: Secure Video Consultation Rooms
CREATE TABLE IF NOT EXISTS video_consultations (
    consultation_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NOT NULL UNIQUE,
    doctor_id INT NOT NULL,
    patient_id INT NOT NULL,
    meeting_reference VARCHAR(64) NOT NULL UNIQUE,
    consultation_status ENUM('SCHEDULED','WAITING_ROOM','IN_PROGRESS','COMPLETED','CANCELLED','EXPIRED') NOT NULL DEFAULT 'SCHEDULED',
    patient_in_waiting_room BOOLEAN NOT NULL DEFAULT FALSE,
    doctor_joined BOOLEAN NOT NULL DEFAULT FALSE,
    patient_joined BOOLEAN NOT NULL DEFAULT FALSE,
    scheduled_start_time DATETIME NOT NULL,
    actual_start_time DATETIME NULL DEFAULT NULL,
    actual_end_time DATETIME NULL DEFAULT NULL,
    doctor_notes TEXT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_vc_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_vc_doc FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_vc_pat FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    INDEX idx_vc_doc_status (doctor_id, consultation_status)
) ENGINE=InnoDB;

-- 12. Feature 5G: Digital Prescriptions Linked to HealthCard
CREATE TABLE IF NOT EXISTS prescriptions (
    prescription_id INT AUTO_INCREMENT PRIMARY KEY,
    prescription_code VARCHAR(32) NOT NULL UNIQUE,
    appointment_id INT NOT NULL,
    consultation_id INT NULL,
    patient_id INT NOT NULL,
    doctor_id INT NOT NULL,
    medical_record_id INT NULL,
    diagnosis_notes VARCHAR(255) NULL,
    medications_summary TEXT NOT NULL,
    clinical_advice TEXT NULL,
    file_name VARCHAR(255) NOT NULL,
    stored_file_name VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_rx_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_rx_vc FOREIGN KEY (consultation_id) REFERENCES video_consultations(consultation_id) ON DELETE SET NULL,
    CONSTRAINT fk_rx_pat FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_rx_doc FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_rx_mr FOREIGN KEY (medical_record_id) REFERENCES medical_records(record_id) ON DELETE SET NULL,
    INDEX idx_rx_pat (patient_id, created_at)
) ENGINE=InnoDB;

INSERT IGNORE INTO users (username, email, password_hash, full_name, phone, role, is_active, avatar_color)
VALUES ('receptionist', 'receptionist@medicare.org', 'pbkdf2$65536$FjEI3hNWKpTCd9XNi/UOWA==$4gFSimLQTFG5vYUZ+kWfnKZVbOcccMHdi7P7VcHquvw=', 'Kavita Menon (Front Desk)', '+1-555-0199', 'RECEPTIONIST', TRUE, '#0284c7');

DROP PROCEDURE IF EXISTS mc_add_col_if_missing;
