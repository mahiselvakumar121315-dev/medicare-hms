-- ============================================================================
-- MediCare – v6 Non-Destructive MySQL 8.0 Migration Script
-- Safely upgrades an existing medicare_db without dropping tables or losing data.
-- Adds: AI Medical Assistant Chatbot, Global Dark/Light Theme System,
--       and EmergencyConnect Geo-Coordinates & Privacy-Safe Audit Logs.
-- ============================================================================

USE medicare_db;

DROP PROCEDURE IF EXISTS mc_add_col_if_missing_v6;
DELIMITER $$
CREATE PROCEDURE mc_add_col_if_missing_v6(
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

CALL mc_add_col_if_missing_v6('emergency_hospitals', 'latitude', 'DECIMAL(10,7) NULL');
CALL mc_add_col_if_missing_v6('emergency_hospitals', 'longitude', 'DECIMAL(10,7) NULL');
CALL mc_add_col_if_missing_v6('emergency_hospitals', 'place_id', 'VARCHAR(120) NULL');

UPDATE emergency_hospitals SET latitude = 12.9783690, longitude = 77.6408360, place_id = 'mc_blr_indiranagar'
 WHERE hospital_name LIKE 'MediCare City General%' AND latitude IS NULL;
UPDATE emergency_hospitals SET latitude = 12.9661980, longitude = 77.5993350, place_id = 'mc_blr_richmond'
 WHERE hospital_name LIKE 'St. Jude Emergency%' AND latitude IS NULL;
UPDATE emergency_hospitals SET latitude = 19.0176150, longitude = 72.8152920, place_id = 'mc_bom_worli'
 WHERE hospital_name LIKE 'MediCare Heart & Vascular%' AND latitude IS NULL;
UPDATE emergency_hospitals SET latitude = 13.0628560, longitude = 80.2512050, place_id = 'mc_maa_greams'
 WHERE hospital_name LIKE 'Apollo Metro Emergency%' AND latitude IS NULL;
UPDATE emergency_hospitals SET latitude = 17.4357230, longitude = 78.4847720, place_id = 'mc_hyd_secunderabad'
 WHERE hospital_name LIKE 'KIMS Emergency%' AND latitude IS NULL;

CREATE TABLE IF NOT EXISTS ai_chat_sessions (
    session_id INT AUTO_INCREMENT PRIMARY KEY,
    session_uuid VARCHAR(64) NOT NULL UNIQUE,
    user_id INT NOT NULL UNIQUE,
    preferred_language ENUM('en', 'ta', 'hi', 'te', 'ml') NOT NULL DEFAULT 'en',
    ai_consent_accepted BOOLEAN NOT NULL DEFAULT FALSE,
    ai_consent_at TIMESTAMP NULL DEFAULT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_aichat_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS ai_chat_messages (
    message_id INT AUTO_INCREMENT PRIMARY KEY,
    session_id INT NOT NULL,
    sender ENUM('USER', 'ASSISTANT') NOT NULL,
    message_text TEXT NOT NULL,
    intent_code VARCHAR(64) NULL,
    language_code ENUM('en', 'ta', 'hi', 'te', 'ml') NOT NULL DEFAULT 'en',
    provider_used VARCHAR(32) NOT NULL DEFAULT 'MEDICAL_KB',
    is_emergency BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_aimsg_session FOREIGN KEY (session_id) REFERENCES ai_chat_sessions(session_id) ON DELETE CASCADE,
    INDEX idx_aimsg_sess_time (session_id, created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS ai_chat_audit (
    audit_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    user_role VARCHAR(32) NOT NULL,
    intent_code VARCHAR(64) NOT NULL,
    provider_used VARCHAR(32) NOT NULL,
    safety_flag VARCHAR(48) NULL,
    details VARCHAR(255) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_aiaudit_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX idx_aiaudit_user (user_id, created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS user_theme_preferences (
    preference_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    theme_mode ENUM('LIGHT', 'DARK', 'SYSTEM') NOT NULL DEFAULT 'LIGHT',
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_theme_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS emergency_audit_logs (
    audit_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NULL,
    action VARCHAR(64) NOT NULL,
    provider_used VARCHAR(32) NOT NULL,
    radius_meters INT NOT NULL DEFAULT 10000,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_eaudit_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE SET NULL,
    INDEX idx_eaudit_time (created_at)
) ENGINE=InnoDB;

DROP PROCEDURE IF EXISTS mc_add_col_if_missing_v6;
