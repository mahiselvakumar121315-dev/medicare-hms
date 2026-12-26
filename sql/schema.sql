-- ============================================================================
-- MediCare – Integrated Healthcare Management System
-- Complete MySQL 8.0 Relational Database Schema (with Paid DocSlot, Live Queue,
-- 24-Hour Rebooking Credits, and Smart Slot Recovery)
-- ============================================================================

CREATE DATABASE IF NOT EXISTS medicare_db
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE medicare_db;

SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS emergency_audit_logs;
DROP TABLE IF EXISTS user_theme_preferences;
DROP TABLE IF EXISTS ai_chat_audit;
DROP TABLE IF EXISTS ai_chat_messages;
DROP TABLE IF EXISTS ai_chat_sessions;
DROP TABLE IF EXISTS emergency_hospitals;
DROP TABLE IF EXISTS voice_admin_config;
DROP TABLE IF EXISTS voice_command_logs;
DROP TABLE IF EXISTS voice_preferences;
DROP TABLE IF EXISTS user_language_preferences;
DROP TABLE IF EXISTS donor_abuse_reports;
DROP TABLE IF EXISTS donor_notification_log;
DROP TABLE IF EXISTS blood_request_responses;
DROP TABLE IF EXISTS donor_preferences;
DROP TABLE IF EXISTS donor_availability;
DROP TABLE IF EXISTS patient_access_audit;
DROP TABLE IF EXISTS patient_qr_tokens;
DROP TABLE IF EXISTS identity_verification;
DROP TABLE IF EXISTS patient_identity;
DROP TABLE IF EXISTS video_config;
DROP TABLE IF EXISTS consultation_audit_logs;
DROP TABLE IF EXISTS prescriptions;
DROP TABLE IF EXISTS video_consultations;
DROP TABLE IF EXISTS notification_logs;
DROP TABLE IF EXISTS delay_compensation;
DROP TABLE IF EXISTS delay_compensation_policy;
DROP TABLE IF EXISTS consultation_logs;
DROP TABLE IF EXISTS queue_tracking;
DROP TABLE IF EXISTS appointment_qr;
DROP TABLE IF EXISTS doctor_schedule;
DROP TABLE IF EXISTS doctor_status;
DROP TABLE IF EXISTS password_resets;
DROP TABLE IF EXISTS notifications;
DROP TABLE IF EXISTS record_authorizations;
DROP TABLE IF EXISTS medical_records;
DROP TABLE IF EXISTS donor_responses;
DROP TABLE IF EXISTS blood_requests;
DROP TABLE IF EXISTS appointment_status_history;
DROP TABLE IF EXISTS appointment_token_history;
DROP TABLE IF EXISTS otp_verifications;
DROP TABLE IF EXISTS queue_tokens;
DROP TABLE IF EXISTS waiting_list;
DROP TABLE IF EXISTS rebooking_credits;
DROP TABLE IF EXISTS payments;
DROP TABLE IF EXISTS appointments;
DROP TABLE IF EXISTS appointment_slots;
DROP TABLE IF EXISTS doctor_availability;
DROP TABLE IF EXISTS medicine_logs;
DROP TABLE IF EXISTS medicine_schedules;
DROP TABLE IF EXISTS medicines;
DROP TABLE IF EXISTS donors;
DROP TABLE IF EXISTS doctors;
DROP TABLE IF EXISTS patients;
DROP TABLE IF EXISTS users;
SET FOREIGN_KEY_CHECKS = 1;

-- 1. Core Users Table (Authentication & RBAC)
CREATE TABLE users (
    user_id INT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    email VARCHAR(120) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(120) NOT NULL,
    phone VARCHAR(25) NOT NULL,
    role ENUM('ADMIN', 'DOCTOR', 'PATIENT', 'DONOR', 'RECEPTIONIST') NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    avatar_color VARCHAR(20) NOT NULL DEFAULT '#0ea5e9',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    last_login_at TIMESTAMP NULL DEFAULT NULL,
    INDEX idx_users_role (role),
    INDEX idx_users_email (email)
) ENGINE=InnoDB;

-- 2. Patients Profile Table
CREATE TABLE patients (
    patient_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    date_of_birth DATE NULL,
    gender ENUM('Male', 'Female', 'Other', 'Prefer not to say') DEFAULT 'Prefer not to say',
    blood_group ENUM('A+', 'A-', 'B+', 'B-', 'AB+', 'AB-', 'O+', 'O-') NULL,
    allergies TEXT NULL,
    chronic_conditions TEXT NULL,
    emergency_contact_name VARCHAR(120) NULL,
    emergency_contact_phone VARCHAR(25) NULL,
    address VARCHAR(255) NULL,
    city VARCHAR(80) NULL,
    height_cm DECIMAL(5,2) NULL,
    weight_kg DECIMAL(5,2) NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_patients_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- 3. Doctors Profile Table
CREATE TABLE doctors (
    doctor_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    specialization VARCHAR(100) NOT NULL,
    qualification VARCHAR(150) NOT NULL,
    experience_years INT NOT NULL DEFAULT 1,
    consultation_fee DECIMAL(10,2) NOT NULL DEFAULT 200.00,
    department VARCHAR(100) NOT NULL,
    bio TEXT NULL,
    hospital_wing VARCHAR(80) DEFAULT 'Main Medical Tower',
    rating DECIMAL(3,2) NOT NULL DEFAULT 4.80,
    is_available BOOLEAN NOT NULL DEFAULT TRUE,
    supports_in_person BOOLEAN NOT NULL DEFAULT TRUE,
    supports_video BOOLEAN NOT NULL DEFAULT TRUE,
    live_status ENUM('AVAILABLE', 'BUSY', 'DELAYED', 'ON_BREAK', 'ON_LEAVE', 'OFFLINE') NOT NULL DEFAULT 'AVAILABLE',
    delay_minutes INT NOT NULL DEFAULT 0,
    status_note VARCHAR(255) NULL,
    status_updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    default_consult_minutes INT NOT NULL DEFAULT 15,
    CONSTRAINT fk_doctors_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX idx_doctors_spec (specialization),
    INDEX idx_doctors_avail (is_available)
) ENGINE=InnoDB;

-- 4. Blood Donors Profile Table
CREATE TABLE donors (
    donor_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    blood_group ENUM('A+', 'A-', 'B+', 'B-', 'AB+', 'AB-', 'O+', 'O-') NOT NULL,
    city VARCHAR(80) NOT NULL,
    state VARCHAR(80) NULL,
    address VARCHAR(255) NULL,
    availability_status ENUM('AVAILABLE', 'UNAVAILABLE', 'TEMPORARILY_UNAVAILABLE', 'PAUSED', 'RECENTLY_DONATED') NOT NULL DEFAULT 'AVAILABLE',
    consent_contact_sharing BOOLEAN NOT NULL DEFAULT FALSE,
    consent_withdrawn_at TIMESTAMP NULL DEFAULT NULL,
    last_donation_date DATE NULL,
    total_donations INT NOT NULL DEFAULT 0,
    age INT NULL,
    weight_kg DECIMAL(5,2) NULL,
    is_medically_screened BOOLEAN NOT NULL DEFAULT FALSE,
    medical_eligibility_notes VARCHAR(255) NULL,
    CONSTRAINT fk_donors_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX idx_donors_bg_city (blood_group, city),
    INDEX idx_donors_status (availability_status)
) ENGINE=InnoDB;

-- 5. MediTrack: Medicines Master & Inventory
CREATE TABLE medicines (
    medicine_id INT AUTO_INCREMENT PRIMARY KEY,
    patient_id INT NOT NULL,
    medicine_name VARCHAR(120) NOT NULL,
    dosage VARCHAR(60) NOT NULL,
    form_type ENUM('Tablet', 'Capsule', 'Syrup', 'Injection', 'Inhaler', 'Drops', 'Ointment') NOT NULL DEFAULT 'Tablet',
    frequency VARCHAR(60) NOT NULL,
    instructions VARCHAR(255) NULL,
    stock_quantity INT NOT NULL DEFAULT 30,
    refill_threshold INT NOT NULL DEFAULT 5,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_medicines_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT chk_stock_nonneg CHECK (stock_quantity >= 0),
    INDEX idx_medicines_patient (patient_id)
) ENGINE=InnoDB;

-- 6. MediTrack: Medicine Schedules
CREATE TABLE medicine_schedules (
    schedule_id INT AUTO_INCREMENT PRIMARY KEY,
    medicine_id INT NOT NULL,
    patient_id INT NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    scheduled_time TIME NOT NULL,
    time_label ENUM('Morning', 'Afternoon', 'Evening', 'Night') NOT NULL DEFAULT 'Morning',
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_medsched_medicine FOREIGN KEY (medicine_id) REFERENCES medicines(medicine_id) ON DELETE CASCADE,
    CONSTRAINT fk_medsched_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT chk_sched_dates CHECK (end_date >= start_date),
    UNIQUE KEY uq_patient_med_time (patient_id, medicine_id, scheduled_time, start_date, end_date),
    INDEX idx_medsched_patient_dates (patient_id, start_date, end_date)
) ENGINE=InnoDB;

-- 7. MediTrack: Daily Dose Adherence Logs
CREATE TABLE medicine_logs (
    log_id INT AUTO_INCREMENT PRIMARY KEY,
    schedule_id INT NOT NULL,
    patient_id INT NOT NULL,
    log_date DATE NOT NULL,
    status ENUM('TAKEN', 'MISSED', 'PENDING', 'SKIPPED') NOT NULL DEFAULT 'PENDING',
    logged_at TIMESTAMP NULL DEFAULT NULL,
    notes VARCHAR(255) NULL,
    CONSTRAINT fk_medlogs_schedule FOREIGN KEY (schedule_id) REFERENCES medicine_schedules(schedule_id) ON DELETE CASCADE,
    CONSTRAINT fk_medlogs_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    UNIQUE KEY uq_sched_date (schedule_id, log_date),
    INDEX idx_medlogs_patient_date (patient_id, log_date)
) ENGINE=InnoDB;

-- 8. DocSlot: Doctor Availability Windows
CREATE TABLE doctor_availability (
    availability_id INT AUTO_INCREMENT PRIMARY KEY,
    doctor_id INT NOT NULL,
    day_of_week TINYINT NOT NULL COMMENT '1=Monday ... 7=Sunday',
    start_time TIME NOT NULL,
    end_time TIME NOT NULL,
    slot_duration_minutes INT NOT NULL DEFAULT 30,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT fk_docavail_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT chk_avail_times CHECK (end_time > start_time),
    UNIQUE KEY uq_doctor_day (doctor_id, day_of_week)
) ENGINE=InnoDB;

-- 9. DocSlot: Materialized Appointment Slots (Atomic Slot Hold & Recovery)
CREATE TABLE appointment_slots (
    slot_id INT AUTO_INCREMENT PRIMARY KEY,
    doctor_id INT NOT NULL,
    slot_date DATE NOT NULL,
    slot_time VARCHAR(10) NOT NULL COMMENT 'HH:mm 24-hour format',
    slot_status ENUM('AVAILABLE', 'RESERVED', 'BOOKED') NOT NULL DEFAULT 'AVAILABLE',
    reserved_by_patient_id INT NULL,
    reserved_until TIMESTAMP NULL DEFAULT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_appslot_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_appslot_res_pat FOREIGN KEY (reserved_by_patient_id) REFERENCES patients(patient_id) ON DELETE SET NULL,
    UNIQUE KEY uq_doc_date_slot (doctor_id, slot_date, slot_time),
    INDEX idx_appslot_status (doctor_id, slot_date, slot_status)
) ENGINE=InnoDB;

-- 10. DocSlot: Appointments (with DB-level Double-Booking & Token Guards)
CREATE TABLE appointments (
    appointment_id INT AUTO_INCREMENT PRIMARY KEY,
    patient_id INT NOT NULL,
    doctor_id INT NOT NULL,
    slot_id INT NULL,
    token_number INT NULL,
    appointment_date DATE NOT NULL,
    time_slot VARCHAR(10) NOT NULL COMMENT 'HH:mm 24-hour format',
    priority ENUM('NORMAL', 'URGENT', 'FOLLOW_UP') NOT NULL DEFAULT 'NORMAL',
    consultation_type ENUM('IN_PERSON', 'VIDEO') NOT NULL DEFAULT 'IN_PERSON',
    reason VARCHAR(255) NOT NULL,
    booking_amount DECIMAL(10,2) NOT NULL DEFAULT 200.00,
    payment_status ENUM('PENDING', 'PAID', 'CREDIT_APPLIED', 'FAILED') NOT NULL DEFAULT 'PENDING',
    status ENUM('PENDING', 'BOOKED', 'CONFIRMED', 'CHECKED_IN', 'WAITING', 'IN_CONSULTATION', 'COMPLETED', 'CANCELLED', 'NO_SHOW') NOT NULL DEFAULT 'CONFIRMED',
    checked_in_at TIMESTAMP NULL DEFAULT NULL,
    consultation_started_at TIMESTAMP NULL DEFAULT NULL,
    consultation_ended_at TIMESTAMP NULL DEFAULT NULL,
    doctor_notes TEXT NULL,
    active_slot_guard VARCHAR(64) GENERATED ALWAYS AS (
        CASE
            WHEN status IN ('PENDING', 'BOOKED', 'CONFIRMED', 'CHECKED_IN', 'WAITING', 'IN_CONSULTATION')
            THEN CONCAT(doctor_id, '_', appointment_date, '_', time_slot)
            ELSE NULL
        END
    ) VIRTUAL,
    active_token_guard VARCHAR(64) GENERATED ALWAYS AS (
        CASE
            WHEN token_number IS NOT NULL THEN CONCAT(doctor_id, '_', appointment_date, '_', token_number)
            ELSE NULL
        END
    ) VIRTUAL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_appt_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_appt_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_appt_slot FOREIGN KEY (slot_id) REFERENCES appointment_slots(slot_id) ON DELETE SET NULL,
    UNIQUE KEY uq_active_doctor_slot (active_slot_guard),
    UNIQUE KEY uq_doctor_date_token (active_token_guard),
    INDEX idx_appt_patient (patient_id, appointment_date),
    INDEX idx_appt_doctor (doctor_id, appointment_date)
) ENGINE=InnoDB;

-- 11. DocSlot: Payments Ledger (Never stores UPI PIN, card numbers, or CVV)
CREATE TABLE payments (
    payment_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NULL,
    slot_id INT NULL,
    patient_id INT NOT NULL,
    amount DECIMAL(10,2) NOT NULL,
    payment_method VARCHAR(40) NOT NULL DEFAULT 'UPI_TEST',
    payment_order_ref VARCHAR(80) NOT NULL UNIQUE,
    transaction_reference VARCHAR(80) NULL UNIQUE,
    gateway_mode VARCHAR(32) NOT NULL DEFAULT 'TEST_PAYMENT_MODE',
    payment_status ENUM('PENDING', 'SUCCESS', 'FAILED', 'CANCELLED') NOT NULL DEFAULT 'PENDING',
    failure_reason VARCHAR(255) NULL,
    payment_date TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_pay_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_pay_slot FOREIGN KEY (slot_id) REFERENCES appointment_slots(slot_id) ON DELETE SET NULL,
    CONSTRAINT fk_pay_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    UNIQUE KEY uq_pay_appt (appointment_id)
) ENGINE=InnoDB;

-- 12. DocSlot: Same-Day Free Rebooking Credits (Expires 11:59:59 PM on cancellation date)
CREATE TABLE rebooking_credits (
    credit_id INT AUTO_INCREMENT PRIMARY KEY,
    credit_code VARCHAR(32) NOT NULL UNIQUE,
    patient_id INT NOT NULL,
    original_appointment_id INT NOT NULL UNIQUE,
    doctor_id INT NOT NULL,
    credit_amount DECIMAL(10,2) NOT NULL DEFAULT 200.00,
    usage_limit INT NOT NULL DEFAULT 1,
    cancellation_date DATE NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL,
    credit_status ENUM('AVAILABLE', 'USED', 'EXPIRED') NOT NULL DEFAULT 'AVAILABLE',
    used_for_appointment_id INT NULL,
    expiry_warned BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT fk_cred_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_cred_orig_appt FOREIGN KEY (original_appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_cred_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_cred_used_appt FOREIGN KEY (used_for_appointment_id) REFERENCES appointments(appointment_id) ON DELETE SET NULL,
    INDEX idx_cred_pat_status (patient_id, credit_status, cancellation_date, expires_at)
) ENGINE=InnoDB;

-- 12B. DocSlot: Mandatory Mobile OTP Verifications (Hashed OTP only - zero plaintext)
CREATE TABLE otp_verifications (
    otp_id INT AUTO_INCREMENT PRIMARY KEY,
    purpose ENUM('REBOOKING', 'PAYMENT') NOT NULL DEFAULT 'REBOOKING',
    patient_id INT NOT NULL,
    credit_id INT NULL,
    payment_order_ref VARCHAR(80) NULL,
    phone_number VARCHAR(25) NOT NULL,
    otp_salt VARCHAR(64) NOT NULL,
    otp_hash VARCHAR(128) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 3,
    verified BOOLEAN NOT NULL DEFAULT FALSE,
    expires_at TIMESTAMP NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_otp_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_otp_credit FOREIGN KEY (credit_id) REFERENCES rebooking_credits(credit_id) ON DELETE CASCADE,
    INDEX idx_otp_pat_cred (patient_id, credit_id, created_at),
    INDEX idx_otp_pat_pay (patient_id, payment_order_ref, created_at)
) ENGINE=InnoDB;

-- 12C. DocSlot: Immutable Token Audit History (Preserves TKN-xxx across cancellations/rebookings)
CREATE TABLE appointment_token_history (
    token_history_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NOT NULL,
    patient_id INT NOT NULL,
    doctor_id INT NOT NULL,
    session_date DATE NOT NULL,
    token_number INT NOT NULL,
    token_code VARCHAR(24) NOT NULL,
    status VARCHAR(32) NOT NULL,
    note VARCHAR(255) NULL,
    recorded_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ath_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_ath_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_ath_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    INDEX idx_ath_pat (patient_id, recorded_at)
) ENGINE=InnoDB;

-- 13. DocSlot: Waiting List & 10-Minute Slot Recovery Offers
CREATE TABLE waiting_list (
    waiting_id INT AUTO_INCREMENT PRIMARY KEY,
    patient_id INT NOT NULL,
    doctor_id INT NOT NULL,
    preferred_date DATE NOT NULL,
    preferred_time VARCHAR(10) NULL COMMENT 'Specific HH:mm or ANY',
    queue_position INT NOT NULL,
    offer_status ENUM('WAITING', 'OFFERED', 'ACCEPTED', 'REJECTED', 'EXPIRED', 'COMPLETED', 'CANCELLED') NOT NULL DEFAULT 'WAITING',
    offered_slot_id INT NULL,
    offered_time_slot VARCHAR(10) NULL,
    offer_expiry_time TIMESTAMP NULL DEFAULT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_wait_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_wait_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_wait_slot FOREIGN KEY (offered_slot_id) REFERENCES appointment_slots(slot_id) ON DELETE SET NULL,
    INDEX idx_wait_doc_date (doctor_id, preferred_date, offer_status, queue_position)
) ENGINE=InnoDB;

-- 14. DocSlot: Live Doctor Queue Tokens
CREATE TABLE queue_tokens (
    token_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NOT NULL UNIQUE,
    doctor_id INT NOT NULL,
    session_date DATE NOT NULL,
    token_number INT NOT NULL,
    queue_status ENUM('WAITING', 'CHECKED_IN', 'IN_CONSULTATION', 'COMPLETED', 'CANCELLED', 'NO_SHOW') NOT NULL DEFAULT 'WAITING',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_qt_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_qt_doc FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    UNIQUE KEY uq_qt_doc_date_tok (doctor_id, session_date, token_number),
    INDEX idx_qt_session (doctor_id, session_date, queue_status)
) ENGINE=InnoDB;

-- 15. DocSlot: Appointment Audit & Cancellation Attempt History
CREATE TABLE appointment_status_history (
    history_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NOT NULL,
    old_status VARCHAR(32) NULL,
    new_status VARCHAR(32) NOT NULL,
    changed_by_user_id INT NULL,
    note VARCHAR(255) NULL,
    changed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ash_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_ash_user FOREIGN KEY (changed_by_user_id) REFERENCES users(user_id) ON DELETE SET NULL
) ENGINE=InnoDB;

-- 16. BloodLink: Blood Requests
CREATE TABLE blood_requests (
    request_id INT AUTO_INCREMENT PRIMARY KEY,
    requester_user_id INT NOT NULL,
    patient_name VARCHAR(120) NOT NULL,
    blood_group_needed ENUM('A+', 'A-', 'B+', 'B-', 'AB+', 'AB-', 'O+', 'O-') NOT NULL,
    units_needed INT NOT NULL DEFAULT 1,
    hospital_name VARCHAR(150) NOT NULL,
    city VARCHAR(80) NOT NULL,
    contact_phone VARCHAR(25) NOT NULL,
    urgency_level ENUM('NORMAL', 'URGENT', 'CRITICAL_EMERGENCY') NOT NULL DEFAULT 'NORMAL',
    is_emergency BOOLEAN NOT NULL DEFAULT FALSE,
    needed_by_date DATE NOT NULL,
    notes VARCHAR(255) NULL,
    status ENUM('PENDING', 'NOTIFIED', 'ACCEPTED', 'DECLINED', 'CONTACT_ALLOWED', 'FULFILLED', 'COMPLETED', 'CANCELLED', 'REJECTED', 'EXPIRED') NOT NULL DEFAULT 'PENDING',
    is_flagged BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_bloodreq_user FOREIGN KEY (requester_user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    CONSTRAINT chk_units_pos CHECK (units_needed > 0 AND units_needed <= 20),
    INDEX idx_bloodreq_bg_status (blood_group_needed, status),
    INDEX idx_bloodreq_emergency (is_emergency, status)
) ENGINE=InnoDB;

-- 17. BloodLink: Donor Responses & Consent Tracking
CREATE TABLE donor_responses (
    response_id INT AUTO_INCREMENT PRIMARY KEY,
    request_id INT NOT NULL,
    donor_id INT NOT NULL,
    response_status ENUM('INTERESTED', 'ACCEPTED', 'DECLINED', 'COMPLETED') NOT NULL DEFAULT 'INTERESTED',
    consent_shared BOOLEAN NOT NULL DEFAULT FALSE,
    message VARCHAR(255) NULL,
    responded_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_donorresp_req FOREIGN KEY (request_id) REFERENCES blood_requests(request_id) ON DELETE CASCADE,
    CONSTRAINT fk_donorresp_donor FOREIGN KEY (donor_id) REFERENCES donors(donor_id) ON DELETE CASCADE,
    UNIQUE KEY uq_req_donor (request_id, donor_id)
) ENGINE=InnoDB;

-- 18. HealthCard: Digital Medical Records
CREATE TABLE medical_records (
    record_id INT AUTO_INCREMENT PRIMARY KEY,
    patient_id INT NOT NULL,
    uploaded_by_user_id INT NOT NULL,
    title VARCHAR(150) NOT NULL,
    category ENUM('LAB_REPORT', 'PRESCRIPTION', 'IMAGING', 'DISCHARGE_SUMMARY', 'VACCINATION', 'OTHER') NOT NULL DEFAULT 'LAB_REPORT',
    record_date DATE NOT NULL,
    hospital_or_lab VARCHAR(150) NULL,
    notes TEXT NULL,
    file_name VARCHAR(255) NOT NULL,
    stored_file_name VARCHAR(255) NOT NULL,
    file_type VARCHAR(100) NOT NULL,
    file_size_bytes BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_medrec_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_medrec_uploader FOREIGN KEY (uploaded_by_user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX idx_medrec_patient (patient_id, record_date)
) ENGINE=InnoDB;

-- 19. HealthCard: Patient-to-Doctor Record Access Authorization
CREATE TABLE record_authorizations (
    auth_id INT AUTO_INCREMENT PRIMARY KEY,
    patient_id INT NOT NULL,
    doctor_id INT NOT NULL,
    is_authorized BOOLEAN NOT NULL DEFAULT TRUE,
    granted_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_recauth_patient FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_recauth_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    UNIQUE KEY uq_patient_doctor_auth (patient_id, doctor_id)
) ENGINE=InnoDB;

-- 20. Integrated Notification System
CREATE TABLE notifications (
    notification_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    type VARCHAR(48) NOT NULL DEFAULT 'SYSTEM',
    title VARCHAR(150) NOT NULL,
    message VARCHAR(500) NOT NULL,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    reference_module VARCHAR(40) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_notif_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX idx_notif_user_read (user_id, is_read, created_at)
) ENGINE=InnoDB;

-- 21. Password Reset Verification Codes
CREATE TABLE password_resets (
    reset_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    reset_code VARCHAR(16) NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    used BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_pwreset_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- 22. DocSlot v3: Timestamped Live Doctor Status Audit Log
CREATE TABLE doctor_status (
    status_log_id INT AUTO_INCREMENT PRIMARY KEY,
    doctor_id INT NOT NULL,
    previous_status ENUM('AVAILABLE', 'BUSY', 'DELAYED', 'ON_BREAK', 'ON_LEAVE', 'OFFLINE') NULL,
    new_status ENUM('AVAILABLE', 'BUSY', 'DELAYED', 'ON_BREAK', 'ON_LEAVE', 'OFFLINE') NOT NULL,
    delay_minutes INT NOT NULL DEFAULT 0,
    note VARCHAR(255) NULL,
    updated_by_user_id INT NULL,
    is_admin_override BOOLEAN NOT NULL DEFAULT FALSE,
    changed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_docstat_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_docstat_user FOREIGN KEY (updated_by_user_id) REFERENCES users(user_id) ON DELETE SET NULL,
    INDEX idx_docstat_doc_time (doctor_id, changed_at)
) ENGINE=InnoDB;

-- 23. DocSlot v3: Admin Date-Specific Doctor Schedules, Breaks & Leave
CREATE TABLE doctor_schedule (
    schedule_id INT AUTO_INCREMENT PRIMARY KEY,
    doctor_id INT NOT NULL,
    schedule_date DATE NOT NULL,
    start_time TIME NULL,
    end_time TIME NULL,
    break_start TIME NULL,
    break_end TIME NULL,
    schedule_type ENUM('REGULAR', 'LEAVE', 'SPECIAL_HOURS') NOT NULL DEFAULT 'REGULAR',
    note VARCHAR(255) NULL,
    created_by_user_id INT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_docsched_doctor FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_docsched_user FOREIGN KEY (created_by_user_id) REFERENCES users(user_id) ON DELETE SET NULL,
    UNIQUE KEY uq_doc_sched_date (doctor_id, schedule_date)
) ENGINE=InnoDB;

-- 24. DocSlot v3: QR Smart Check-in (SHA-256 hash only)
CREATE TABLE appointment_qr (
    qr_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NOT NULL UNIQUE,
    qr_token_hash VARCHAR(128) NOT NULL UNIQUE,
    expires_at TIMESTAMP NOT NULL,
    is_used BOOLEAN NOT NULL DEFAULT FALSE,
    used_at TIMESTAMP NULL DEFAULT NULL,
    checked_in_by_user_id INT NULL,
    checkin_method ENUM('QR_SCAN', 'MANUAL_FALLBACK') NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_qr_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_qr_user FOREIGN KEY (checked_in_by_user_id) REFERENCES users(user_id) ON DELETE SET NULL,
    INDEX idx_qr_hash (qr_token_hash)
) ENGINE=InnoDB;

-- 25. DocSlot v3: Smart Waiting Time Predictor Snapshots
CREATE TABLE queue_tracking (
    tracking_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NOT NULL,
    doctor_id INT NOT NULL,
    estimated_wait_minutes INT NULL,
    patients_ahead INT NOT NULL DEFAULT 0,
    doctor_status_snapshot VARCHAR(32) NOT NULL,
    predictor_status ENUM('READY', 'UNAVAILABLE') NOT NULL DEFAULT 'READY',
    formula_summary VARCHAR(255) NULL,
    calculated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_qttrack_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_qttrack_doc FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    INDEX idx_qttrack_appt (appointment_id, calculated_at)
) ENGINE=InnoDB;

-- 26. DocSlot v3: Historical Consultation Durations
CREATE TABLE consultation_logs (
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

-- 27. DocSlot v3: Admin Delay Compensation Policy & Audit History
CREATE TABLE delay_compensation_policy (
    policy_id INT PRIMARY KEY DEFAULT 1,
    is_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    delay_threshold_minutes INT NOT NULL DEFAULT 30,
    compensation_amount DECIMAL(10,2) NOT NULL DEFAULT 50.00,
    compensation_type VARCHAR(40) NOT NULL DEFAULT 'SERVICE_CREDIT',
    max_per_appointment INT NOT NULL DEFAULT 1,
    updated_by_user_id INT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB;

CREATE TABLE delay_compensation (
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
    status ENUM('ISSUED', 'REJECTED') NOT NULL,
    decision_reason VARCHAR(255) NOT NULL,
    evaluated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dc_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_dc_pat FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_dc_doc FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    INDEX idx_dc_pat (patient_id, status)
) ENGINE=InnoDB;

-- 28. DocSlot v3: Notification Delivery Audit Logs
CREATE TABLE notification_logs (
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

-- 29. DocSlot v3/v4: Secure Video Consultations (10 lifecycle statuses + consent + token version invalidation)
CREATE TABLE video_consultations (
    consultation_id INT AUTO_INCREMENT PRIMARY KEY,
    appointment_id INT NOT NULL UNIQUE,
    doctor_id INT NOT NULL,
    patient_id INT NOT NULL,
    meeting_reference VARCHAR(64) NOT NULL UNIQUE,
    consultation_status ENUM('SCHEDULED', 'ROOM_CREATED', 'WAITING', 'WAITING_ROOM', 'DOCTOR_JOINED', 'PATIENT_JOINED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED', 'EXPIRED', 'FAILED') NOT NULL DEFAULT 'ROOM_CREATED',
    patient_in_waiting_room BOOLEAN NOT NULL DEFAULT FALSE,
    doctor_joined BOOLEAN NOT NULL DEFAULT FALSE,
    patient_joined BOOLEAN NOT NULL DEFAULT FALSE,
    doctor_joined_at DATETIME NULL DEFAULT NULL,
    patient_joined_at DATETIME NULL DEFAULT NULL,
    patient_consent_accepted BOOLEAN NOT NULL DEFAULT FALSE,
    patient_consent_at DATETIME NULL DEFAULT NULL,
    token_version INT NOT NULL DEFAULT 1,
    failure_reason VARCHAR(255) NULL,
    scheduled_start_time DATETIME NOT NULL,
    expires_at DATETIME NULL DEFAULT NULL,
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

-- 30. DocSlot v3/v4: Digital Prescriptions Linked to HealthCard
CREATE TABLE prescriptions (
    prescription_id INT AUTO_INCREMENT PRIMARY KEY,
    prescription_code VARCHAR(32) NOT NULL UNIQUE,
    appointment_id INT NOT NULL,
    consultation_id INT NULL,
    patient_id INT NOT NULL,
    doctor_id INT NOT NULL,
    medical_record_id INT NULL,
    diagnosis_notes VARCHAR(255) NULL,
    medications_summary TEXT NOT NULL,
    dosage_instructions VARCHAR(255) NULL,
    duration_text VARCHAR(100) NULL,
    follow_up_date DATE NULL,
    clinical_advice TEXT NULL,
    doctor_confirmed BOOLEAN NOT NULL DEFAULT TRUE,
    file_name VARCHAR(255) NOT NULL,
    stored_file_name VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_rx_appt FOREIGN KEY (appointment_id) REFERENCES appointments(appointment_id) ON DELETE CASCADE,
    CONSTRAINT fk_rx_vc FOREIGN KEY (consultation_id) REFERENCES video_consultations(consultation_id) ON DELETE SET NULL,
    CONSTRAINT fk_rx_pat FOREIGN KEY (patient_id) REFERENCES patients(patient_id) ON DELETE CASCADE,
    CONSTRAINT fk_rx_doc FOREIGN KEY (doctor_id) REFERENCES doctors(doctor_id) ON DELETE CASCADE,
    CONSTRAINT fk_rx_mr FOREIGN KEY (medical_record_id) REFERENCES medical_records(record_id) ON DELETE SET NULL,
    INDEX idx_rx_pat (patient_id, created_at)
) ENGINE=InnoDB;

-- 31. DocSlot v4: Video Consultation Security & Lifecycle Audit Logs
CREATE TABLE consultation_audit_logs (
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

-- 32. DocSlot v4: Admin Global Video Consultation Configuration (secrets stay in server env/properties)
CREATE TABLE video_config (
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

-- 33. v5 Feature Two: MediCare One-ID Unified Patient Identity
CREATE TABLE patient_identity (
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

-- 34. v5 Feature Two: OTP Identity Contact Verifications (Hashed OTP & Contact ref only)
CREATE TABLE identity_verification (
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

-- 35. v5 Feature Two: Revocable One-ID QR Tokens (SHA-256 hash only)
CREATE TABLE patient_qr_tokens (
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

-- 36. v5 Security & One-ID Patient Access Audit Trail
CREATE TABLE patient_access_audit (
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

-- 37. v5 Feature Three: Blood Donor Availability Calendar
CREATE TABLE donor_availability (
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

-- 38. v5 Feature Three: Donor Privacy & Request Frequency Preferences
CREATE TABLE donor_preferences (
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

-- 39. v5 Feature Three: Consent-Gated Blood Request Responses
CREATE TABLE blood_request_responses (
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

-- 40. v5 Feature Three: Deduplicated Donor Notification Delivery Log
CREATE TABLE donor_notification_log (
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

-- 41. v5 Feature Three: Abuse Reports & Admin Moderation
CREATE TABLE donor_abuse_reports (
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

-- 42. v5 Feature Four: User Language Preferences (en, ta, hi, te, ml)
CREATE TABLE user_language_preferences (
    preference_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    language_code ENUM('en', 'ta', 'hi', 'te', 'ml') NOT NULL DEFAULT 'en',
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_lang_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- 43. v5 Feature One: Voice Assistant User Consent & Privacy Preferences
CREATE TABLE voice_preferences (
    pref_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    voice_consent_accepted BOOLEAN NOT NULL DEFAULT FALSE,
    voice_consent_at TIMESTAMP NULL DEFAULT NULL,
    preferred_language ENUM('en', 'ta', 'hi', 'te', 'ml') NOT NULL DEFAULT 'en',
    privacy_mode BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_vpref_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- 44. v5 Feature One: Allowlisted Voice Intent Execution Log (Zero audio / zero PII)
CREATE TABLE voice_command_logs (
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

-- 45. v5 Feature One: Admin Voice Assistant Governance
CREATE TABLE voice_admin_config (
    config_id INT PRIMARY KEY DEFAULT 1,
    voice_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    allowed_intents VARCHAR(600) NOT NULL DEFAULT 'VIEW_MEDICINES,ADD_MEDICINE_REMINDER,VIEW_APPOINTMENTS,BOOK_APPOINTMENT,VIEW_TOKENS,CHECK_WAIT_TIME,SEARCH_DONORS,VIEW_BLOOD_REQUESTS,VIEW_HEALTH_RECORDS,VIEW_PRESCRIPTIONS,FIND_HOSPITALS,EMERGENCY_CONTACTS',
    updated_by_user_id INT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB;

-- 46. v5/v6 EmergencyConnect: Hospital & Emergency Helpline Directory (with Geo Coordinates)
CREATE TABLE emergency_hospitals (
    hospital_id INT AUTO_INCREMENT PRIMARY KEY,
    hospital_name VARCHAR(150) NOT NULL,
    city VARCHAR(80) NOT NULL,
    emergency_phone VARCHAR(40) NOT NULL,
    ambulance_phone VARCHAR(40) NOT NULL,
    address VARCHAR(255) NOT NULL,
    latitude DECIMAL(10,7) NULL,
    longitude DECIMAL(10,7) NULL,
    place_id VARCHAR(120) NULL,
    has_trauma_center BOOLEAN NOT NULL DEFAULT TRUE,
    has_blood_bank BOOLEAN NOT NULL DEFAULT TRUE,
    is_24x7 BOOLEAN NOT NULL DEFAULT TRUE
) ENGINE=InnoDB;

-- 47. v6 AI Medical Assistant: User Consent & Session Container
CREATE TABLE ai_chat_sessions (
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

-- 48. v6 AI Medical Assistant: Minimized Chat History (Clearable by User)
CREATE TABLE ai_chat_messages (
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

-- 49. v6 AI Medical Assistant: Privacy & Safety Audit Log
CREATE TABLE ai_chat_audit (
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

-- 50. v6 Global Dark and Light Theme System
CREATE TABLE user_theme_preferences (
    preference_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    theme_mode ENUM('LIGHT', 'DARK', 'SYSTEM') NOT NULL DEFAULT 'LIGHT',
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_theme_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- 51. v6 EmergencyConnect Service Usage Audit (Never stores raw GPS coordinates)
CREATE TABLE emergency_audit_logs (
    audit_id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NULL,
    action VARCHAR(64) NOT NULL,
    provider_used VARCHAR(32) NOT NULL,
    radius_meters INT NOT NULL DEFAULT 10000,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_eaudit_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE SET NULL,
    INDEX idx_eaudit_time (created_at)
) ENGINE=InnoDB;
