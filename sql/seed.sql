-- ============================================================================
-- MediCare – Integrated Healthcare Management System
-- Sample Seed Data (with Paid ₹200 DocSlot Appointments, Tokens, Payments,
-- Rebooking Credits, and Waiting List Entries)
--
-- Demo Passwords:
--   Admin   (admin / admin@medicare.org)         -> Admin@123
--   Doctor  (dr.sharma / sharma@medicare.org)    -> Doctor@123
--   Doctor  (dr.patel / patel@medicare.org)      -> Doctor@123
--   Doctor  (dr.chen / chen@medicare.org)        -> Doctor@123
--   Doctor  (dr.nair / nair@medicare.org)        -> Doctor@123
--   Patient (aarav / aarav@medicare.org)         -> Patient@123
--   Patient (meera / meera@medicare.org)         -> Patient@123
--   Donor        (rohan / rohan@medicare.org)           -> Donor@123
--   Donor        (ananya / ananya@medicare.org)         -> Donor@123
--   Donor        (vikram / vikram@medicare.org)         -> Donor@123
--   Receptionist (receptionist / receptionist@medicare.org)-> Reception@123
-- ============================================================================

USE medicare_db;

-- 1. Users
INSERT INTO users (user_id, username, email, password_hash, full_name, phone, role, is_active, avatar_color) VALUES
(1, 'admin',        'admin@medicare.org',        'pbkdf2$65536$LAgCpvOl9RrdUnMxErj0+w==$/scz9ugkT0GmIgNuEzW0RB1bnP0ZJ0BIOSKR8bhvoIQ=', 'Dr. Vikramaditya Rao (Admin)', '+1-555-0100', 'ADMIN',        TRUE, '#7c3aed'),
(2, 'dr.sharma',    'sharma@medicare.org',       'pbkdf2$65536$U4zxz+BqKw85AnlYRpWuhA==$VBEJabn20z7l3MnBh6DM54dGYsNTDTCDnRd9t012t9k=', 'Dr. Priya Sharma',             '+1-555-0101', 'DOCTOR',       TRUE, '#0284c7'),
(3, 'dr.patel',     'patel@medicare.org',        'pbkdf2$65536$U4zxz+BqKw85AnlYRpWuhA==$VBEJabn20z7l3MnBh6DM54dGYsNTDTCDnRd9t012t9k=', 'Dr. Arjun Patel',              '+1-555-0102', 'DOCTOR',       TRUE, '#0d9488'),
(4, 'dr.chen',      'chen@medicare.org',         'pbkdf2$65536$U4zxz+BqKw85AnlYRpWuhA==$VBEJabn20z7l3MnBh6DM54dGYsNTDTCDnRd9t012t9k=', 'Dr. Elena Chen',               '+1-555-0103', 'DOCTOR',       TRUE, '#2563eb'),
(5, 'dr.nair',      'nair@medicare.org',         'pbkdf2$65536$U4zxz+BqKw85AnlYRpWuhA==$VBEJabn20z7l3MnBh6DM54dGYsNTDTCDnRd9t012t9k=', 'Dr. Kavya Nair',               '+1-555-0104', 'DOCTOR',       TRUE, '#6366f1'),
(6, 'aarav',        'aarav@medicare.org',        'pbkdf2$65536$mqg4H/GuzdFJvqgPgiL9IA==$yR3u1232g6/9aY8dF//SQTGxFDGiUDQoIVChaqiiSck=', 'Aarav Mehta',                  '+1-555-0201', 'PATIENT',      TRUE, '#0ea5e9'),
(7, 'meera',        'meera@medicare.org',        'pbkdf2$65536$mqg4H/GuzdFJvqgPgiL9IA==$yR3u1232g6/9aY8dF//SQTGxFDGiUDQoIVChaqiiSck=', 'Meera Kapoor',                 '+1-555-0202', 'PATIENT',      TRUE, '#14b8a6'),
(8, 'rohan',        'rohan@medicare.org',        'pbkdf2$65536$3a0guzchXLASZHP1Rk2JPw==$0xsxkr3TOVHHMCbuvHsvWm7kXVbG0RMKIHSubk0emw0=', 'Rohan Verma',                  '+1-555-0301', 'DONOR',        TRUE, '#e11d48'),
(9, 'ananya',       'ananya@medicare.org',       'pbkdf2$65536$3a0guzchXLASZHP1Rk2JPw==$0xsxkr3TOVHHMCbuvHsvWm7kXVbG0RMKIHSubk0emw0=', 'Ananya Iyer',                  '+1-555-0302', 'DONOR',        TRUE, '#db2777'),
(10,'vikram',       'vikram@medicare.org',       'pbkdf2$65536$3a0guzchXLASZHP1Rk2JPw==$0xsxkr3TOVHHMCbuvHsvWm7kXVbG0RMKIHSubk0emw0=', 'Vikram Singh',                 '+1-555-0303', 'DONOR',        TRUE, '#dc2626'),
(11,'receptionist', 'receptionist@medicare.org', 'pbkdf2$65536$FjEI3hNWKpTCd9XNi/UOWA==$4gFSimLQTFG5vYUZ+kWfnKZVbOcccMHdi7P7VcHquvw=', 'Kavita Menon (Front Desk)',    '+1-555-0199', 'RECEPTIONIST', TRUE, '#0284c7');

-- 2. Patients
INSERT INTO patients (patient_id, user_id, date_of_birth, gender, blood_group, allergies, chronic_conditions, emergency_contact_name, emergency_contact_phone, address, city, height_cm, weight_kg) VALUES
(1, 6, '1994-07-18', 'Male',   'O+', 'Penicillin, Dust Mites', 'Mild Seasonal Asthma', 'Neha Mehta',   '+1-555-0299', '742 Horizon Medical Blvd, Apt 4B', 'Bengaluru', 176.00, 72.50),
(2, 7, '1989-11-04', 'Female', 'A+', 'Sulfa Drugs',            'Hypothyroidism',       'Kabir Kapoor', '+1-555-0288', '118 Greenway Gardens',             'Mumbai',    163.00, 58.00);

-- 3. Doctors (Clinic Consultation Fee + Fixed ₹200 DocSlot Booking Fee)
INSERT INTO doctors (doctor_id, user_id, specialization, qualification, experience_years, consultation_fee, department, bio, hospital_wing, rating, is_available, supports_in_person, supports_video, live_status, default_consult_minutes) VALUES
(1, 2, 'Cardiology',       'MD, DM (Cardiology), FACC',     14, 800.00, 'Heart & Vascular Institute',  'Senior Interventional Cardiologist specializing in preventive heart care, echocardiography, and hypertension management.', 'North Wing - Floor 4', 4.95, TRUE, TRUE, TRUE,  'AVAILABLE', 15),
(2, 3, 'General Medicine', 'MD (Internal Medicine)',        10, 500.00, 'Internal Medicine',           'Board-certified internist focused on metabolic disorders, preventive diagnostics, and chronic disease management.',        'Main Tower - Floor 2', 4.85, TRUE, TRUE, TRUE,  'AVAILABLE', 12),
(3, 4, 'Dermatology',      'MD (Dermatology), DDVL',         9, 600.00, 'Dermatology & Aesthetics',    'Clinical dermatologist experienced in autoimmune skin conditions, allergy testing, and laser therapeutics.',             'East Pavilion - Floor 3', 4.90, TRUE, TRUE, TRUE,  'AVAILABLE', 15),
(4, 5, 'Pediatrics',       'MD (Pediatrics), Fellowship',   12, 550.00, 'Child & Adolescent Health',   'Compassionate pediatrician focused on immunization schedules, respiratory wellness, and developmental care.',             'South Wing - Floor 1', 4.92, TRUE, TRUE, FALSE, 'AVAILABLE', 20);

-- 4. Donors
INSERT INTO donors (donor_id, user_id, blood_group, city, state, address, availability_status, consent_contact_sharing, last_donation_date, total_donations, age, weight_kg, medical_eligibility_notes) VALUES
(1, 8,  'O+', 'Bengaluru', 'Karnataka',   'Indiranagar 100ft Rd', 'AVAILABLE',        TRUE,  DATE_SUB(CURDATE(), INTERVAL 110 DAY), 6, 28, 74.00, 'Healthy non-smoker, regular voluntary donor'),
(2, 9,  'O-', 'Bengaluru', 'Karnataka',   'Koramangala 4th Block','AVAILABLE',        TRUE,  DATE_SUB(CURDATE(), INTERVAL 145 DAY), 4, 26, 61.50, 'Universal red cell donor, cleared recent screening'),
(3, 10, 'A+', 'Mumbai',    'Maharashtra', 'Bandra West',          'RECENTLY_DONATED', FALSE, DATE_SUB(CURDATE(), INTERVAL 25 DAY),  3, 31, 79.00, 'Eligible after 90-day recovery window');

-- 5. MediTrack: Medicines
INSERT INTO medicines (medicine_id, patient_id, medicine_name, dosage, form_type, frequency, instructions, stock_quantity, refill_threshold) VALUES
(1, 1, 'Montelukast Sodium', '10 mg',   'Tablet',  'Once Daily',  'Take after dinner with water',               18, 5),
(2, 1, 'Vitamin D3 Cholecalciferol', '2000 IU', 'Capsule', 'Once Daily', 'Take with morning breakfast',     24, 6),
(3, 1, 'Budesonide Inhaler', '200 mcg', 'Inhaler', 'Twice Daily', 'Rinse mouth after inhalation',               4,  5),
(4, 1, 'Omega-3 Fish Oil',   '1000 mg', 'Capsule', 'Once Daily',  'Take after lunch',                          12, 5),
(5, 2, 'Levothyroxine',      '50 mcg',  'Tablet',  'Once Daily',  'Take on empty stomach 30 min before meal',  22, 7);

-- 6. MediTrack: Schedules
INSERT INTO medicine_schedules (schedule_id, medicine_id, patient_id, start_date, end_date, scheduled_time, time_label, is_active) VALUES
(1, 2, 1, DATE_SUB(CURDATE(), INTERVAL 14 DAY), DATE_ADD(CURDATE(), INTERVAL 30 DAY), '08:00:00', 'Morning',   TRUE),
(2, 3, 1, DATE_SUB(CURDATE(), INTERVAL 14 DAY), DATE_ADD(CURDATE(), INTERVAL 30 DAY), '08:30:00', 'Morning',   TRUE),
(3, 4, 1, DATE_SUB(CURDATE(), INTERVAL 10 DAY), DATE_ADD(CURDATE(), INTERVAL 20 DAY), '13:30:00', 'Afternoon', TRUE),
(4, 3, 1, DATE_SUB(CURDATE(), INTERVAL 14 DAY), DATE_ADD(CURDATE(), INTERVAL 30 DAY), '20:30:00', 'Evening',   TRUE),
(5, 1, 1, DATE_SUB(CURDATE(), INTERVAL 14 DAY), DATE_ADD(CURDATE(), INTERVAL 30 DAY), '21:30:00', 'Night',     TRUE),
(6, 5, 2, DATE_SUB(CURDATE(), INTERVAL 20 DAY), DATE_ADD(CURDATE(), INTERVAL 60 DAY), '07:00:00', 'Morning',   TRUE);

-- 7. MediTrack: Logs
INSERT INTO medicine_logs (schedule_id, patient_id, log_date, status, logged_at, notes) VALUES
(1, 1, DATE_SUB(CURDATE(), INTERVAL 6 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 6 DAY), '08:12:00'), 'On time'),
(2, 1, DATE_SUB(CURDATE(), INTERVAL 6 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 6 DAY), '08:35:00'), 'On time'),
(4, 1, DATE_SUB(CURDATE(), INTERVAL 6 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 6 DAY), '20:40:00'), 'Evening dose'),
(5, 1, DATE_SUB(CURDATE(), INTERVAL 6 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 6 DAY), '21:35:00'), 'Before bed'),
(1, 1, DATE_SUB(CURDATE(), INTERVAL 5 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 5 DAY), '08:05:00'), NULL),
(2, 1, DATE_SUB(CURDATE(), INTERVAL 5 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 5 DAY), '08:31:00'), NULL),
(3, 1, DATE_SUB(CURDATE(), INTERVAL 5 DAY), 'MISSED', TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 5 DAY), '18:00:00'), 'Missed while commuting'),
(5, 1, DATE_SUB(CURDATE(), INTERVAL 5 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 5 DAY), '21:40:00'), NULL),
(1, 1, DATE_SUB(CURDATE(), INTERVAL 4 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 4 DAY), '08:00:00'), NULL),
(2, 1, DATE_SUB(CURDATE(), INTERVAL 4 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 4 DAY), '08:45:00'), NULL),
(3, 1, DATE_SUB(CURDATE(), INTERVAL 4 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 4 DAY), '13:45:00'), NULL),
(4, 1, DATE_SUB(CURDATE(), INTERVAL 4 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 4 DAY), '20:30:00'), NULL),
(5, 1, DATE_SUB(CURDATE(), INTERVAL 4 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 4 DAY), '21:30:00'), NULL),
(1, 1, DATE_SUB(CURDATE(), INTERVAL 3 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 3 DAY), '08:10:00'), NULL),
(2, 1, DATE_SUB(CURDATE(), INTERVAL 3 DAY), 'MISSED', TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 3 DAY), '12:00:00'), 'Forgot inhaler at home'),
(3, 1, DATE_SUB(CURDATE(), INTERVAL 3 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 3 DAY), '13:30:00'), NULL),
(4, 1, DATE_SUB(CURDATE(), INTERVAL 3 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 3 DAY), '20:45:00'), NULL),
(5, 1, DATE_SUB(CURDATE(), INTERVAL 3 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 3 DAY), '21:30:00'), NULL),
(1, 1, DATE_SUB(CURDATE(), INTERVAL 2 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 2 DAY), '08:02:00'), NULL),
(2, 1, DATE_SUB(CURDATE(), INTERVAL 2 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 2 DAY), '08:30:00'), NULL),
(3, 1, DATE_SUB(CURDATE(), INTERVAL 2 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 2 DAY), '13:35:00'), NULL),
(4, 1, DATE_SUB(CURDATE(), INTERVAL 2 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 2 DAY), '20:30:00'), NULL),
(5, 1, DATE_SUB(CURDATE(), INTERVAL 2 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 2 DAY), '21:32:00'), NULL),
(1, 1, DATE_SUB(CURDATE(), INTERVAL 1 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 1 DAY), '08:04:00'), NULL),
(2, 1, DATE_SUB(CURDATE(), INTERVAL 1 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 1 DAY), '08:33:00'), NULL),
(3, 1, DATE_SUB(CURDATE(), INTERVAL 1 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 1 DAY), '13:40:00'), NULL),
(4, 1, DATE_SUB(CURDATE(), INTERVAL 1 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 1 DAY), '20:35:00'), NULL),
(5, 1, DATE_SUB(CURDATE(), INTERVAL 1 DAY), 'TAKEN',  TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 1 DAY), '21:30:00'), NULL),
(1, 1, CURDATE(),                           'TAKEN',  NOW(), 'Morning dose taken');

-- 8. DocSlot: Doctor Availability (Mon-Sun 08:00-20:00 flexible slots for easy testing across all days)
INSERT INTO doctor_availability (doctor_id, day_of_week, start_time, end_time, slot_duration_minutes, is_active) VALUES
(1, 1, '09:00:00', '17:00:00', 30, TRUE), (1, 2, '09:00:00', '17:00:00', 30, TRUE), (1, 3, '09:00:00', '17:00:00', 30, TRUE),
(1, 4, '09:00:00', '18:00:00', 30, TRUE), (1, 5, '09:00:00', '17:00:00', 30, TRUE), (1, 6, '10:00:00', '15:00:00', 30, TRUE), (1, 7, '10:00:00', '14:00:00', 30, TRUE),
(2, 1, '09:00:00', '17:00:00', 30, TRUE), (2, 2, '09:00:00', '17:00:00', 30, TRUE), (2, 3, '09:00:00', '17:00:00', 30, TRUE),
(2, 4, '09:00:00', '17:00:00', 30, TRUE), (2, 5, '09:00:00', '17:00:00', 30, TRUE), (2, 6, '09:30:00', '14:00:00', 30, TRUE), (2, 7, '10:00:00', '13:00:00', 30, TRUE),
(3, 1, '10:00:00', '16:00:00', 30, TRUE), (3, 2, '10:00:00', '16:00:00', 30, TRUE), (3, 3, '10:00:00', '16:00:00', 30, TRUE),
(3, 4, '10:00:00', '16:00:00', 30, TRUE), (3, 5, '10:00:00', '16:00:00', 30, TRUE), (3, 6, '10:00:00', '14:00:00', 30, TRUE),
(4, 1, '09:00:00', '15:00:00', 30, TRUE), (4, 2, '09:00:00', '15:00:00', 30, TRUE), (4, 3, '09:00:00', '15:00:00', 30, TRUE),
(4, 4, '09:00:00', '15:00:00', 30, TRUE), (4, 5, '09:00:00', '15:00:00', 30, TRUE), (4, 6, '09:00:00', '13:00:00', 30, TRUE);

-- 9. DocSlot: Seed Materialized Slots + Appointments + Payments + Tokens
INSERT INTO appointment_slots (slot_id, doctor_id, slot_date, slot_time, slot_status) VALUES
(1, 1, DATE_SUB(CURDATE(), INTERVAL 12 DAY), '10:00', 'BOOKED'),
(2, 2, DATE_ADD(CURDATE(), INTERVAL 1 DAY),  '10:30', 'BOOKED'),
(3, 3, DATE_ADD(CURDATE(), INTERVAL 3 DAY),  '11:00', 'BOOKED'),
(4, 1, DATE_ADD(CURDATE(), INTERVAL 1 DAY),  '11:00', 'BOOKED'),
(5, 2, DATE_SUB(CURDATE(), INTERVAL 5 DAY),  '14:00', 'BOOKED');

INSERT INTO appointments (appointment_id, patient_id, doctor_id, slot_id, token_number, appointment_date, time_slot, priority, consultation_type, reason, booking_amount, payment_status, status, doctor_notes) VALUES
(1, 1, 1, 1, 101, DATE_SUB(CURDATE(), INTERVAL 12 DAY), '10:00', 'NORMAL',    'IN_PERSON', 'Annual cardiac wellness & ECG review',    200.00, 'PAID', 'COMPLETED', 'Normal sinus rhythm, vitals stable.'),
(2, 1, 2, 2, 101, DATE_ADD(CURDATE(), INTERVAL 1 DAY),  '10:30', 'FOLLOW_UP', 'IN_PERSON', 'Respiratory follow-up & lung function',   200.00, 'PAID', 'CONFIRMED', NULL),
(3, 1, 3, 3, 101, DATE_ADD(CURDATE(), INTERVAL 3 DAY),  '11:00', 'NORMAL',    'VIDEO',     'Dust allergy follow-up video consult',    200.00, 'PAID', 'CONFIRMED', NULL),
(4, 2, 1, 4, 101, DATE_ADD(CURDATE(), INTERVAL 1 DAY),  '11:00', 'URGENT',    'IN_PERSON', 'Recurring palpitations & BP monitoring',  200.00, 'PAID', 'WAITING',   NULL),
(5, 2, 2, 5, 101, DATE_SUB(CURDATE(), INTERVAL 5 DAY),  '14:00', 'FOLLOW_UP', 'IN_PERSON', 'Thyroid panel TSH follow-up',             200.00, 'PAID', 'COMPLETED', 'Continue Levothyroxine 50mcg daily.');

-- DocSlot v3 Seed: Default Compensation Policy, Historical Consultation Durations & Seed Video Room
INSERT INTO delay_compensation_policy (policy_id, is_enabled, delay_threshold_minutes, compensation_amount, compensation_type, max_per_appointment)
VALUES (1, TRUE, 30, 50.00, 'SERVICE_CREDIT', 1);

INSERT INTO consultation_logs (appointment_id, doctor_id, patient_id, actual_duration_minutes, notes, started_at, ended_at) VALUES
(1, 1, 1, 14, 'Normal sinus rhythm, vitals stable.', DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_ADD(DATE_SUB(NOW(), INTERVAL 12 DAY), INTERVAL 14 MINUTE)),
(5, 2, 2, 12, 'Continue Levothyroxine 50mcg daily.', DATE_SUB(NOW(), INTERVAL 5 DAY),  DATE_ADD(DATE_SUB(NOW(), INTERVAL 5 DAY),  INTERVAL 12 MINUTE));

INSERT INTO video_config (config_id, join_window_before_minutes, join_window_after_minutes, session_expiry_minutes, require_patient_consent, video_service_enabled, stun_server_url)
VALUES (1, 15, 90, 90, TRUE, TRUE, 'stun:stun.l.google.com:19302');

INSERT INTO video_consultations (appointment_id, doctor_id, patient_id, meeting_reference, consultation_status, scheduled_start_time, expires_at)
VALUES (3, 3, 1, 'MC-ROOM-SEED-0003', 'ROOM_CREATED', TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 3 DAY), '11:00:00'), DATE_ADD(TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 3 DAY), '11:00:00'), INTERVAL 90 MINUTE));

INSERT INTO consultation_audit_logs (consultation_id, appointment_id, actor_user_id, actor_role, event_type, previous_status, new_status, details)
VALUES (1, 3, 6, 'PATIENT', 'ROOM_CREATED', NULL, 'ROOM_CREATED', 'Video consultation room provisioned upon appointment booking confirmation.');

INSERT INTO doctor_status (doctor_id, previous_status, new_status, delay_minutes, note, updated_by_user_id, is_admin_override) VALUES
(1, NULL, 'AVAILABLE', 0, 'Morning OPD session started on schedule', 2, FALSE),
(2, NULL, 'AVAILABLE', 0, 'Internal Medicine OPD open', 3, FALSE),
(3, NULL, 'AVAILABLE', 0, 'Tele-dermatology & clinic open', 4, FALSE),
(4, NULL, 'AVAILABLE', 0, 'Pediatrics clinic open (In-Person)', 5, FALSE);

INSERT INTO payments (appointment_id, slot_id, patient_id, amount, payment_method, payment_order_ref, transaction_reference, gateway_mode, payment_status) VALUES
(1, 1, 1, 200.00, 'GPAY',   'MC-ORD-SEED-01', 'MC-TXN-SEED-0001', 'TEST_PAYMENT_MODE', 'SUCCESS'),
(2, 2, 1, 200.00, 'PHONEPE','MC-ORD-SEED-02', 'MC-TXN-SEED-0002', 'TEST_PAYMENT_MODE', 'SUCCESS'),
(3, 3, 1, 200.00, 'PAYTM',  'MC-ORD-SEED-03', 'MC-TXN-SEED-0003', 'TEST_PAYMENT_MODE', 'SUCCESS'),
(4, 4, 2, 200.00, 'GPAY',   'MC-ORD-SEED-04', 'MC-TXN-SEED-0004', 'TEST_PAYMENT_MODE', 'SUCCESS'),
(5, 5, 2, 200.00, 'UPI_QR', 'MC-ORD-SEED-05', 'MC-TXN-SEED-0005', 'TEST_PAYMENT_MODE', 'SUCCESS');

INSERT INTO queue_tokens (appointment_id, doctor_id, session_date, token_number, queue_status) VALUES
(1, 1, DATE_SUB(CURDATE(), INTERVAL 12 DAY), 101, 'COMPLETED'),
(2, 2, DATE_ADD(CURDATE(), INTERVAL 1 DAY),  101, 'WAITING'),
(3, 3, DATE_ADD(CURDATE(), INTERVAL 3 DAY),  101, 'WAITING'),
(4, 1, DATE_ADD(CURDATE(), INTERVAL 1 DAY),  101, 'WAITING'),
(5, 2, DATE_SUB(CURDATE(), INTERVAL 5 DAY),  101, 'COMPLETED');

INSERT INTO appointment_token_history (appointment_id, patient_id, doctor_id, session_date, token_number, token_code, status, note) VALUES
(1, 1, 1, DATE_SUB(CURDATE(), INTERVAL 12 DAY), 101, 'TKN-101', 'COMPLETED', 'Seed completed consultation'),
(2, 1, 2, DATE_ADD(CURDATE(), INTERVAL 1 DAY),  101, 'TKN-101', 'CONFIRMED', 'Paid ₹200 via PhonePe (Test Mode)'),
(3, 1, 3, DATE_ADD(CURDATE(), INTERVAL 3 DAY),  101, 'TKN-101', 'CONFIRMED', 'Paid ₹200 via Paytm (Test Mode)'),
(4, 2, 1, DATE_ADD(CURDATE(), INTERVAL 1 DAY),  101, 'TKN-101', 'WAITING',   'Paid ₹200 via Google Pay (Test Mode)'),
(5, 2, 2, DATE_SUB(CURDATE(), INTERVAL 5 DAY),  101, 'TKN-101', 'COMPLETED', 'Seed completed consultation');

INSERT INTO appointment_status_history (appointment_id, old_status, new_status, changed_by_user_id, note) VALUES
(1, NULL, 'COMPLETED', 2, 'Seed completed consultation'),
(2, NULL, 'CONFIRMED', 6, 'Paid ₹200 booking confirmed'),
(3, NULL, 'CONFIRMED', 6, 'Paid ₹200 booking confirmed'),
(4, NULL, 'WAITING',   7, 'Paid ₹200 booking confirmed and queued'),
(5, NULL, 'COMPLETED', 3, 'Seed completed consultation');

-- 10. BloodLink: Blood Requests & Responses
INSERT INTO blood_requests (request_id, requester_user_id, patient_name, blood_group_needed, units_needed, hospital_name, city, contact_phone, urgency_level, is_emergency, needed_by_date, notes, status) VALUES
(1, 6, 'Suresh Mehta',  'O+', 2, 'MediCare City General Hospital', 'Bengaluru', '+1-555-0201', 'CRITICAL_EMERGENCY', TRUE,  CURDATE(), 'Urgent orthopedic surgery transfusion required.', 'PENDING'),
(2, 7, 'Radha Kapoor',  'O-', 1, 'St. Jude Specialty Center',       'Bengaluru', '+1-555-0202', 'URGENT',             TRUE,  DATE_ADD(CURDATE(), INTERVAL 1 DAY), 'Pre-operative reserve requirement.', 'PENDING'),
(3, 6, 'Karan Malhotra','A+', 1, 'MediCare Heart Institute',       'Mumbai',    '+1-555-0201', 'NORMAL',             FALSE, DATE_ADD(CURDATE(), INTERVAL 5 DAY), 'Scheduled elective procedure.', 'ACCEPTED');

INSERT INTO donor_responses (request_id, donor_id, response_status, consent_shared, message) VALUES
(1, 1, 'INTERESTED', TRUE,  'Available today after 2 PM, can reach MediCare City General within 30 mins.'),
(3, 3, 'ACCEPTED',   FALSE, 'Confirmed availability for Mumbai Blood Bank.');

-- 11. HealthCard: Medical Records & Authorizations
INSERT INTO medical_records (record_id, patient_id, uploaded_by_user_id, title, category, record_date, hospital_or_lab, notes, file_name, stored_file_name, file_type, file_size_bytes) VALUES
(1, 1, 6, 'Complete Blood Count (CBC) & Lipid Panel', 'LAB_REPORT',  DATE_SUB(CURDATE(), INTERVAL 15 DAY), 'MediCare Diagnostics Lab', 'Routine annual blood chemistry panel. All parameters within reference range.', 'CBC_Lipid_Panel_Aarav.txt', 'seed_cbc_aarav.txt', 'text/plain', 642),
(2, 1, 6, '12-Lead Electrocardiogram (ECG) Summary',  'IMAGING',     DATE_SUB(CURDATE(), INTERVAL 12 DAY), 'Heart & Vascular Institute','Normal sinus rhythm 72 bpm reviewed during cardiology visit.',                    'ECG_Report_Aarav.txt',     'seed_ecg_aarav.txt', 'text/plain', 538),
(3, 2, 7, 'Thyroid Function Test (TSH, T3, T4)',      'LAB_REPORT',  DATE_SUB(CURDATE(), INTERVAL 7 DAY),  'Metropolis Clinical Labs',  'TSH stabilized at 2.4 mIU/L.',                                                  'Thyroid_Panel_Meera.txt',  'seed_tsh_meera.txt', 'text/plain', 495);

INSERT INTO record_authorizations (patient_id, doctor_id, is_authorized) VALUES
(1, 1, TRUE),
(1, 2, TRUE),
(2, 1, TRUE),
(2, 2, TRUE);

-- 12. Notifications
INSERT INTO notifications (user_id, type, title, message, is_read, reference_module) VALUES
(6, 'MEDICINE_REMINDER',     'Low Stock Alert: Budesonide Inhaler',       'Only 4 doses remaining (threshold: 5). Please schedule a refill soon.', FALSE, 'meditrack'),
(6, 'APPOINTMENT_CONFIRMED', 'Appointment Confirmed (Token #001)',         'Dr. Arjun Patel tomorrow at 10:30 AM. ₹200 booking verified.',           FALSE, 'docslot'),
(6, 'DONOR_RESPONSE',        'Donor Responded to Blood Request #1',        'A compatible O+ donor in Bengaluru has consented to share contact info.', FALSE, 'bloodlink'),
(6, 'RECORD_UPLOADED',       'HealthCard Record Archived',                 '12-Lead ECG Summary was securely added to your Digital HealthCard.',      TRUE,  'healthcard'),
(2, 'APPOINTMENT_REMINDER',  'Upcoming Urgent Consultation: Meera Kapoor', 'Urgent Cardiology consultation tomorrow at 11:00 AM (Token #001).',        FALSE, 'docslot'),
(8, 'EMERGENCY_BLOOD',       'CRITICAL: O+ Blood Needed in Bengaluru',     'MediCare City General Hospital urgently needs 2 units of O+ blood.',      FALSE, 'bloodlink'),
(9, 'EMERGENCY_BLOOD',       'URGENT: O- Blood Needed in Bengaluru',       'St. Jude Specialty Center requests 1 unit of O- blood.',                  FALSE, 'bloodlink');

-- 13. v5 MediCare One-ID, Language Preferences, Donor Calendar, Voice & EmergencyConnect
INSERT INTO patient_identity (patient_id, medicare_id, verification_status) VALUES
(1, 'MC-PAT-8F3C2A91', 'VERIFIED'),
(2, 'MC-PAT-4B7E1D60', 'VERIFIED');

INSERT INTO user_language_preferences (user_id, language_code) VALUES
(1, 'en'), (6, 'en'), (7, 'en'), (8, 'en');

INSERT INTO donor_preferences (donor_id, request_notifications_enabled, expiry_reminder_enabled, preferred_request_area, max_requests_per_period, period_days) VALUES
(1, TRUE, TRUE, 'Bengaluru', 5, 7),
(2, TRUE, TRUE, 'Bengaluru', 3, 7),
(3, TRUE, TRUE, 'Mumbai', 4, 7);

INSERT INTO donor_availability (donor_id, available_date, start_time, end_time, status, note) VALUES
(1, CURDATE(), '09:00:00', '18:00:00', 'AVAILABLE', 'Available for emergency hospital calls'),
(1, DATE_ADD(CURDATE(), INTERVAL 1 DAY), '10:00:00', '17:00:00', 'AVAILABLE', 'Confirmed daytime window'),
(2, CURDATE(), '10:00:00', '16:00:00', 'AVAILABLE', 'Bengaluru South sector'),
(3, DATE_ADD(CURDATE(), INTERVAL 2 DAY), '09:00:00', '14:00:00', 'AVAILABLE', 'Mumbai Blood Bank hub');

INSERT INTO blood_request_responses (blood_request_id, donor_id, response_status, message, responded_at, contact_consent_at) VALUES
(1, 1, 'CONTACT_ALLOWED', 'Available today after 2 PM, can reach MediCare City General within 30 mins.', NOW(), NOW()),
(3, 3, 'ACCEPTED', 'Confirmed availability for Mumbai Blood Bank.', NOW(), NULL);

INSERT INTO voice_admin_config (config_id, voice_enabled) VALUES (1, TRUE);

INSERT INTO emergency_hospitals (hospital_name, city, emergency_phone, ambulance_phone, address, latitude, longitude, place_id, has_trauma_center, has_blood_bank, is_24x7) VALUES
('MediCare City General & Trauma Center', 'Bengaluru', '080-4000-1080', '108', '100 Feet Road, Indiranagar, Bengaluru', 12.9783690, 77.6408360, 'mc_blr_indiranagar', TRUE, TRUE, TRUE),
('St. Jude Emergency & Cardiac Care', 'Bengaluru', '080-4111-9111', '102', 'Richmond Circle, Bengaluru', 12.9661980, 77.5993350, 'mc_blr_richmond', TRUE, TRUE, TRUE),
('MediCare Heart & Vascular Emergency Hub', 'Mumbai', '022-4000-1080', '108', 'Worli Sea Face, Mumbai', 19.0176150, 72.8152920, 'mc_bom_worli', TRUE, TRUE, TRUE),
('Apollo Metro Emergency & Blood Bank', 'Chennai', '044-2829-3333', '108', 'Greams Road, Chennai', 13.0628560, 80.2512050, 'mc_maa_greams', TRUE, TRUE, TRUE),
('KIMS Emergency Trauma Institute', 'Hyderabad', '040-4488-5000', '108', 'Minister Road, Secunderabad, Hyderabad', 17.4357230, 78.4847720, 'mc_hyd_secunderabad', TRUE, TRUE, TRUE);

-- 14. v6 Default Theme Preferences
INSERT INTO user_theme_preferences (user_id, theme_mode) VALUES
(1, 'LIGHT'), (6, 'LIGHT'), (7, 'LIGHT'), (8, 'LIGHT');
