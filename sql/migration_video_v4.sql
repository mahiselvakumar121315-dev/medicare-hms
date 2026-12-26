-- ============================================================================
-- MediCare – DocSlot v4 Non-Destructive Video Consultation Upgrade Migration
-- Upgrades video_consultations, prescriptions, and creates audit & config tables
-- without removing any existing data.
-- ============================================================================

USE medicare_db;

DROP PROCEDURE IF EXISTS mc_add_col_if_missing_v4;
DELIMITER $$
CREATE PROCEDURE mc_add_col_if_missing_v4(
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

ALTER TABLE video_consultations
    MODIFY COLUMN consultation_status ENUM(
        'SCHEDULED','ROOM_CREATED','WAITING','WAITING_ROOM',
        'DOCTOR_JOINED','PATIENT_JOINED','IN_PROGRESS',
        'COMPLETED','CANCELLED','EXPIRED','FAILED'
    ) NOT NULL DEFAULT 'ROOM_CREATED';

CALL mc_add_col_if_missing_v4('video_consultations', 'doctor_joined_at', 'DATETIME NULL DEFAULT NULL');
CALL mc_add_col_if_missing_v4('video_consultations', 'patient_joined_at', 'DATETIME NULL DEFAULT NULL');
CALL mc_add_col_if_missing_v4('video_consultations', 'patient_consent_accepted', 'BOOLEAN NOT NULL DEFAULT FALSE');
CALL mc_add_col_if_missing_v4('video_consultations', 'patient_consent_at', 'DATETIME NULL DEFAULT NULL');
CALL mc_add_col_if_missing_v4('video_consultations', 'token_version', 'INT NOT NULL DEFAULT 1');
CALL mc_add_col_if_missing_v4('video_consultations', 'failure_reason', 'VARCHAR(255) NULL');
CALL mc_add_col_if_missing_v4('video_consultations', 'expires_at', 'DATETIME NULL DEFAULT NULL');

CALL mc_add_col_if_missing_v4('prescriptions', 'dosage_instructions', 'VARCHAR(255) NULL');
CALL mc_add_col_if_missing_v4('prescriptions', 'duration_text', 'VARCHAR(100) NULL');
CALL mc_add_col_if_missing_v4('prescriptions', 'follow_up_date', 'DATE NULL');
CALL mc_add_col_if_missing_v4('prescriptions', 'doctor_confirmed', 'BOOLEAN NOT NULL DEFAULT TRUE');
CALL mc_add_col_if_missing_v4('prescriptions', 'updated_at', 'TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP');

CREATE TABLE IF NOT EXISTS consultation_audit_logs (
    audit_id INT AUTO_INCREMENT PRIMARY KEY,
    consultation_id INT NULL,
    appointment_id INT NOT NULL,
    actor_user_id INT NULL,
    actor_role VARCHAR(32) NULL,
    event_type VARCHAR(64) NOT NULL,
    previous_status VARCHAR(32) NULL,
    new_status VARCHAR(32) NULL,
    details VARCHAR(500) NULL,
    ip_address VARCHAR(64) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_caudit_vc FOREIGN KEY (consultation_id) REFERENCES video_consultations(consultation_id) ON DELETE SET NULL,
    CONSTRAINT fk_caudit_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_caudit_user FOREIGN KEY (actor_user_id) REFERENCES users(user_id) ON DELETE SET NULL,
    INDEX idx_caudit_appt (appointment_id, created_at),
    INDEX idx_caudit_vc (consultation_id, created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS video_config (
    config_id INT PRIMARY KEY DEFAULT 1,
    join_window_before_minutes INT NOT NULL DEFAULT 15,
    join_window_after_minutes INT NOT NULL DEFAULT 90,
    session_expiry_minutes INT NOT NULL DEFAULT 90,
    require_patient_consent BOOLEAN NOT NULL DEFAULT TRUE,
    video_service_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    stun_server_url VARCHAR(255) NOT NULL DEFAULT 'stun:stun.l.google.com:19302',
    turn_server_url VARCHAR(255) NULL,
    updated_by_user_id INT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB;

INSERT IGNORE INTO video_config (config_id, join_window_before_minutes, join_window_after_minutes, session_expiry_minutes, require_patient_consent, video_service_enabled, stun_server_url)
VALUES (1, 15, 90, 90, TRUE, TRUE, 'stun:stun.l.google.com:19302');

DROP PROCEDURE IF EXISTS mc_add_col_if_missing_v4;
