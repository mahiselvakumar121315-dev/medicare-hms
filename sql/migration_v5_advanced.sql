-- ============================================================================
-- MediCare – v5 Non-Destructive MySQL 8.0 Migration Script
-- Upgrades existing medicare_db safely without dropping tables or losing data.
-- Adds: MediCare One-ID, Multi-Language Preferences, Blood Donor Availability
--       Calendar + Consent Matching, Voice Assistant & EmergencyConnect.
-- ============================================================================

USE medicare_db;

DROP PROCEDURE IF EXISTS mc_add_col_if_missing_v5;
DELIMITER $$
CREATE PROCEDURE mc_add_col_if_missing_v5(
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

ALTER TABLE donors
    MODIFY COLUMN availability_status ENUM('AVAILABLE','UNAVAILABLE','TEMPORARILY_UNAVAILABLE','PAUSED','RECENTLY_DONATED') NOT NULL DEFAULT 'AVAILABLE';
CALL mc_add_col_if_missing_v5('donors', 'consent_withdrawn_at', 'TIMESTAMP NULL DEFAULT NULL');
CALL mc_add_col_if_missing_v5('donors', 'is_medically_screened', 'BOOLEAN NOT NULL DEFAULT FALSE');

ALTER TABLE blood_requests
    MODIFY COLUMN status ENUM('PENDING','NOTIFIED','ACCEPTED','DECLINED','CONTACT_ALLOWED','FULFILLED','COMPLETED','CANCELLED','REJECTED','EXPIRED') NOT NULL DEFAULT 'PENDING';
CALL mc_add_col_if_missing_v5('blood_requests', 'is_flagged', 'BOOLEAN NOT NULL DEFAULT FALSE');

CREATE TABLE IF NOT EXISTS patient_identity (
    identity_id INT AUTO_INCREMENT PRIMARY KEY,
    patient_id INT NOT NULL UNIQUE,
    medicare_id VARCHAR(24) NOT NULL UNIQUE,
    verification_status ENUM('UNVERIFIED', 'PENDING', 'VERIFIED', 'SUSPENDED') NOT NULL DEFAULT 'PENDING',
    duplicate_reported BOOLEAN NOT NULL DEFAULT FALSE,
    duplicate_notes VARCHAR(255) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_pid_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    INDEX idx_pid_medicare (medicare_id),
    INDEX idx_pid_status (verification_status)
) ENGINE=InnoDB;

INSERT IGNORE INTO patient_identity (patient_id, medicare_id, verification_status)
SELECT p.patient_id, UPPER(CONCAT('MC-PAT-', SUBSTRING(SHA2(CONCAT('mc_salt_', p.patient_id, '_', u.username), 256), 1, 8))), 'VERIFIED'
FROM patients p JOIN users u ON p.user_id = u.user_id;

CREATE TABLE IF NOT EXISTS identity_verification (
    verification_id INT AUTO_INCREMENT PRIMARY KEY,
    patient_id INT NULL,
    user_id INT NULL,
    contact_type ENUM('PHONE', 'EMAIL') NOT NULL DEFAULT 'PHONE',
    contact_hash_or_reference VARCHAR(128) NOT NULL,
    masked_contact VARCHAR(80) NOT NULL,
    otp_salt VARCHAR(64) NOT NULL,
    otp_hash VARCHAR(128) NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 3,
    resend_count INT NOT NULL DEFAULT 0,
    verified_at TIMESTAMP NULL DEFAULT NULL,
    status ENUM('PENDING', 'VERIFIED', 'EXPIRED', 'LOCKED') NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_idver_pat FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_idver_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX idx_idver_ref (contact_hash_or_reference, status, created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS patient_qr_tokens (
    qr_id INT AUTO_INCREMENT PRIMARY KEY,
    patient_id INT NOT NULL,
    token_hash VARCHAR(128) NOT NULL UNIQUE,
    purpose VARCHAR(64) NOT NULL DEFAULT 'CLINICAL_IDENTITY',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL,
    revoked_at TIMESTAMP NULL DEFAULT NULL,
    status ENUM('ACTIVE', 'REVOKED', 'EXPIRED') NOT NULL DEFAULT 'ACTIVE',
    CONSTRAINT fk_pqr_pat FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    INDEX idx_pqr_pat_status (patient_id, status, expires_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS patient_access_audit (
    audit_id INT AUTO_INCREMENT PRIMARY KEY,
    patient_id INT NULL,
    actor_user_id INT NULL,
    actor_role VARCHAR(32) NULL,
    action VARCHAR(64) NOT NULL,
    resource_type VARCHAR(48) NOT NULL,
    resource_id INT NULL,
    access_result ENUM('ALLOWED', 'DENIED') NOT NULL DEFAULT 'ALLOWED',
    details VARCHAR(255) NULL,
    ip_address VARCHAR(64) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_paudit_pat FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_paudit_actor FOREIGN KEY (actor_user_id) REFERENCES users(user_id) ON DELETE SET NULL,
    INDEX idx_paudit_pat_time (patient_id, created_at),
    INDEX idx_paudit_actor (actor_user_id, created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS donor_availability (
    availability_id INT AUTO_INCREMENT PRIMARY KEY,
    donor_id INT NOT NULL,
    available_date DATE NOT NULL,
    start_time TIME NULL,
    end_time TIME NULL,
    status ENUM('AVAILABLE', 'UNAVAILABLE', 'TEMPORARILY_UNAVAILABLE', 'PAUSED') NOT NULL DEFAULT 'AVAILABLE',
    note VARCHAR(255) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_davail_donor FOREIGN KEY (donor_id) REFERENCES donors(donor_id) ON DELETE CASCADE,
    UNIQUE KEY uq_donor_date_slot (donor_id, available_date, start_time),
    INDEX idx_davail_date_status (available_date, status)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS donor_preferences (
    preference_id INT AUTO_INCREMENT PRIMARY KEY,
    donor_id INT NOT NULL UNIQUE,
    request_notifications_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    expiry_reminder_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    preferred_request_area VARCHAR(120) NULL,
    max_requests_per_period INT NOT NULL DEFAULT 3,
    period_days INT NOT NULL DEFAULT 7,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_dpref_donor FOREIGN KEY (donor_id) REFERENCES donors(donor_id) ON DELETE CASCADE
) ENGINE=InnoDB;

INSERT IGNORE INTO donor_preferences (donor_id, request_notifications_enabled, expiry_reminder_enabled, preferred_request_area)
SELECT donor_id, TRUE, TRUE, city FROM donors;

CREATE TABLE IF NOT EXISTS blood_request_responses (
    response_id INT AUTO_INCREMENT PRIMARY KEY,
    blood_request_id INT NOT NULL,
    donor_id INT NOT NULL,
    response_status ENUM('NOTIFIED', 'ACCEPTED', 'DECLINED', 'CONTACT_ALLOWED', 'FULFILLED', 'CANCELLED', 'EXPIRED') NOT NULL DEFAULT 'NOTIFIED',
    message VARCHAR(255) NULL,
    responded_at TIMESTAMP NULL DEFAULT NULL,
    contact_consent_at TIMESTAMP NULL DEFAULT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_brresp_req FOREIGN KEY (blood_request_id) REFERENCES blood_requests(request_id) ON DELETE CASCADE,
    CONSTRAINT fk_brresp_donor FOREIGN KEY (donor_id) REFERENCES donors(donor_id) ON DELETE CASCADE,
    UNIQUE KEY uq_brresp_req_donor (blood_request_id, donor_id),
    INDEX idx_brresp_donor (donor_id, response_status)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS donor_notification_log (
    notification_id INT AUTO_INCREMENT PRIMARY KEY,
    donor_id INT NOT NULL,
    blood_request_id INT NOT NULL,
    notification_type VARCHAR(48) NOT NULL,
    delivery_status ENUM('SENT', 'SKIPPED_LIMIT', 'FAILED') NOT NULL DEFAULT 'SENT',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dnlog_donor FOREIGN KEY (donor_id) REFERENCES donors(donor_id) ON DELETE CASCADE,
    CONSTRAINT fk_dnlog_req FOREIGN KEY (blood_request_id) REFERENCES blood_requests(request_id) ON DELETE CASCADE,
    UNIQUE KEY uq_donor_req_notif (donor_id, blood_request_id, notification_type)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS donor_abuse_reports (
    report_id INT AUTO_INCREMENT PRIMARY KEY,
    reporter_user_id INT NOT NULL,
    target_donor_id INT NULL,
    target_request_id INT NULL,
    reason VARCHAR(255) NOT NULL,
    status ENUM('OPEN', 'REVIEWED', 'DISMISSED', 'ACTION_TAKEN') NOT NULL DEFAULT 'OPEN',
    admin_note VARCHAR(255) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_drep_reporter FOREIGN KEY (reporter_user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    CONSTRAINT fk_drep_donor FOREIGN KEY (target_donor_id) REFERENCES donors(donor_id) ON DELETE CASCADE,
    CONSTRAINT fk_drep_req FOREIGN KEY (target_request_id) REFERENCES blood_requests(request_id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS user_language_preferences (
    preference_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    language_code ENUM('en', 'ta', 'hi', 'te', 'ml') NOT NULL DEFAULT 'en',
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_lang_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS voice_preferences (
    pref_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    voice_consent_accepted BOOLEAN NOT NULL DEFAULT FALSE,
    voice_consent_at TIMESTAMP NULL DEFAULT NULL,
    preferred_language ENUM('en', 'ta', 'hi', 'te', 'ml') NOT NULL DEFAULT 'en',
    privacy_mode BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_vpref_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS voice_command_logs (
    log_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    user_role VARCHAR(32) NOT NULL,
    intent_code VARCHAR(64) NOT NULL,
    language_code VARCHAR(10) NOT NULL DEFAULT 'en',
    action_status ENUM('EXECUTED', 'CONFIRMATION_REQUIRED', 'REJECTED', 'UNKNOWN', 'ERROR') NOT NULL DEFAULT 'EXECUTED',
    error_code VARCHAR(64) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_vclog_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX idx_vclog_user_time (user_id, created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS voice_admin_config (
    config_id INT PRIMARY KEY DEFAULT 1,
    voice_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    allowed_intents VARCHAR(600) NOT NULL DEFAULT 'VIEW_MEDICINES,ADD_MEDICINE_REMINDER,VIEW_APPOINTMENTS,BOOK_APPOINTMENT,VIEW_TOKENS,CHECK_WAIT_TIME,SEARCH_DONORS,VIEW_BLOOD_REQUESTS,VIEW_HEALTH_RECORDS,VIEW_PRESCRIPTIONS,FIND_HOSPITALS,EMERGENCY_CONTACTS',
    updated_by_user_id INT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB;

INSERT IGNORE INTO voice_admin_config (config_id, voice_enabled) VALUES (1, TRUE);

CREATE TABLE IF NOT EXISTS emergency_hospitals (
    hospital_id INT AUTO_INCREMENT PRIMARY KEY,
    hospital_name VARCHAR(150) NOT NULL,
    city VARCHAR(80) NOT NULL,
    emergency_phone VARCHAR(40) NOT NULL,
    ambulance_phone VARCHAR(40) NOT NULL,
    address VARCHAR(255) NOT NULL,
    has_trauma_center BOOLEAN NOT NULL DEFAULT TRUE,
    has_blood_bank BOOLEAN NOT NULL DEFAULT TRUE,
    is_24x7 BOOLEAN NOT NULL DEFAULT TRUE
) ENGINE=InnoDB;

DROP PROCEDURE IF EXISTS mc_add_col_if_missing_v5;
