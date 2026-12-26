# MediCare – Integrated Healthcare Management System

A full-stack hospital technology platform built strictly with **HTML5, CSS3, JavaScript, Java (Jakarta Servlets + JDBC), and MySQL 8.0**.

---

## 1. Architecture & Folder Structure

```text
Medicare/
├── pom.xml                                  # Maven build (Java 21, Embedded Tomcat 10.1, MySQL Connector/J, Jackson)
├── run.ps1                                  # Windows PowerShell build & launch helper
├── README.md
├── sql/
│   ├── schema.sql                           # 46 relational tables, PK/FK constraints, unique slot, One-ID, donor calendar, voice & audit guards
│   ├── seed.sql                             # Salted PBKDF2 demo accounts (incl. Receptionist) & realistic clinical/DocSlot/v5 seed data
│   ├── migration_docslot_v3.sql             # Non-destructive MySQL 8.0 migration for DocSlot v3
│   ├── migration_video_v4.sql               # Non-destructive MySQL 8.0 migration for DocSlot v4 Video Consults, Consent & Audit Logs
│   └── migration_v5_advanced.sql            # Non-destructive MySQL 8.0 migration for Voice Assistant, One-ID, Donor Calendar & Multi-Language
├── uploads/medical_records/                 # Secure uploaded medical document storage
└── src/main/
    ├── resources/
    │   └── db.properties                    # MySQL connection configuration (overridable via env vars)
    ├── java/com/medicare/
    │   ├── Main.java                        # Embedded Tomcat 10.1 server entry point
    │   ├── config/DBConfig.java             # JDBC connection factory & config loader
    │   ├── util/
    │   │   ├── AuthFilter.java              # HTTP-only session check, RBAC, security headers
    │   │   ├── JsonUtil.java                # Jackson JSON request/response helpers
    │   │   ├── PasswordUtil.java            # PBKDF2WithHmacSHA256 (65,536 iterations + 16-byte random salt)
    │   │   └── ValidationUtil.java          # Server-side input, date, blood group, dosage & file validation
    │   ├── service/
    │   │   ├── PaymentGatewayService.java   # UPI Payment Order & Server Verification (Razorpay HMAC / Test Mode)
    │   │   └── OtpProviderService.java      # Salted SHA-256 Mobile OTP Verification (Twilio / Webhook / Local Inbox)
    │   ├── dao/
    │   │   ├── UserDAO.java
    │   │   ├── PatientDAO.java
    │   │   ├── DoctorDAO.java
    │   │   ├── DonorDAO.java
    │   │   ├── MedicineDAO.java
    │   │   ├── AppointmentDAO.java
    │   │   ├── BloodRequestDAO.java
    │   │   ├── MedicalRecordDAO.java
    │   │   ├── NotificationDAO.java
    │   │   ├── DashboardDAO.java
│   │   │   ├── SmartQueueDAO.java           # Waiting-time predictor, QR SHA-256 check-in & delay compensation
│   │   │   └── VideoConsultationDAO.java    # Authenticated WebRTC rooms, signaling & HealthCard prescriptions
    │   │   ├── IdentityDAO.java             # MediCare One-ID (MC-PAT-XXXXXXXX), OTP challenge hashes, QR tokens & access audit
    │   │   ├── DonorCalendarDAO.java        # Blood donor availability calendar, privacy-preserving matching & moderation
    │   │   └── VoiceAssistantDAO.java       # Allowlisted Voice Healthcare Assistant intents, rate limit & EmergencyConnect
    │   └── servlet/
    │       ├── HealthServlet.java           # GET /api/health
    │       ├── AuthServlet.java             # /api/auth/* (login, register + OTP, logout, me, profile, password reset, CSRF token)
    │       ├── DashboardServlet.java        # GET /api/dashboard (role-specific real DB metrics)
    │       ├── MediTrackServlet.java        # /api/meditrack/* (Module 1)
    │       ├── DocSlotServlet.java          # /api/docslot/* (Module 2 + Predictor, QR, Live Status, Credits)
│   │       ├── ReceptionServlet.java        # /api/reception/* (Receptionist QR & manual fallback check-in)
│   │       ├── VideoConsultationServlet.java# /api/video/* (WebRTC signaling, waiting room, digital prescriptions)
    │       ├── IdentityServlet.java         # /api/identity/* (MediCare One-ID profile, OTP verification, revocable QR & audit)
    │       ├── LanguagePreferenceServlet.java# /api/preferences/language (Multi-Language Healthcare Mode persistence)
    │       ├── DonorCalendarServlet.java    # /api/donors/* & /api/blood/* (Donor calendar, matching, responses & abuse reports)
    │       ├── VoiceCommandServlet.java     # /api/voice/command, /api/voice/emergency, /api/voice/admin
    │       ├── VoicePreferenceServlet.java  # /api/voice/preferences (consent & privacy mode)
    │       ├── BloodLinkServlet.java        # /api/bloodlink/* (Module 3)
    │       ├── HealthCardServlet.java       # /api/healthcard/* (Module 4 + multipart upload/download)
    │       ├── NotificationServlet.java     # /api/notifications/*
    │       └── AdminServlet.java            # /api/admin/*
    └── webapp/
        ├── WEB-INF/web.xml
        ├── index.html                       # Full-screen hospital glassmorphism Login & Registration page
        ├── app.html                         # Unified role-based dashboard & 4-module application shell
        ├── assets/hospital-bg.jpg           # Modern hospital lobby background image
        │   ├── js/{translation-loader.js,language-manager.js}
        │   └── translations/{en.json,ta.json,hi.json,te.json,ml.json}
        ├── css/{variables.css,splash.css,login.css,app.css}
        └── js/{api.js,charts.js,qrgen.js,splash.js,login.js,dashboard.js,meditrack.js,docslot.js,reception.js,webrtc-room.js,bloodlink.js,healthcard.js,emergency.js,voice-assistant.js,app.js}
```

---

## 2. Database Setup (MySQL 8.0)

1. Ensure MySQL Server 8.0 is running on `localhost:3306`.
2. Execute the schema and seed SQL scripts in order (fresh install), **or** run the non-destructive v3 migration on an existing database:
   ```powershell
   & "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe" -u root -p < sql/schema.sql
   & "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe" -u root -p < sql/seed.sql
   # For existing databases preserving prior data:
   & "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe" -u root -p medicare_db < sql/migration_docslot_v3.sql
   & "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe" -u root -p medicare_db < sql/migration_video_v4.sql
   & "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe" -u root -p medicare_db < sql/migration_v5_advanced.sql
   ```
3. Configure credentials in `src/main/resources/db.properties` **or** override with environment variables before starting:
   - `MEDICARE_DB_URL` (`jdbc:mysql://localhost:3306/medicare_db?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Kolkata`)
   - `MEDICARE_DB_USER` (e.g. `root`)
   - `MEDICARE_DB_PASSWORD`
   - `MEDICARE_PORT` (default `8090`)
   - `MEDICARE_APP_TIMEZONE` (default `Asia/Kolkata`)

---

## 2B. DocSlot Payment Gateway & OTP Provider Setup

MediCare's DocSlot module never stores UPI PINs, card PINs, or CVVs, and never stores or returns plaintext OTPs in HTTP responses or server logs.

### Payment Gateway (`PaymentGatewayService.java`)
Configured in `src/main/resources/db.properties` or environment variables:
- `payment.gateway.mode` / `MEDICARE_PAYMENT_MODE`:
  - `TEST_PAYMENT_MODE` *(default for demonstration)*: Clearly labelled 4-step test checkout (`Select UPI Option` -> `Mobile Phone & OTP Verification` -> `Authorized App Demo PIN Simulator` -> `Token Generation`) supporting Google Pay, PhonePe, Paytm, Other UPI Apps, and UPI ID/QR with `PENDING` / `SUCCESS` / `FAILED` / `CANCELLED` states and retry flow. Real UPI PINs are never transmitted or stored in MediCare.
  - `RAZORPAY` *(production UPI gateway)*: Set `RAZORPAY_KEY_ID` and `RAZORPAY_KEY_SECRET` (in `db.properties` or env vars). Bookings confirm only after server-side `HmacSHA256` signature verification.

### Mobile OTP Provider (`OtpProviderService.java`)
Configured in `src/main/resources/db.properties` or environment variables:
- `otp.provider.mode` / `MEDICARE_OTP_MODE`:
  - `LOCAL_FILE_INBOX` *(default for offline demo)*: Generates a 6-digit OTP, stores only its salted SHA-256 hash in MySQL (`otp_verifications`), enforces 5-minute expiry and 3 retry attempts, and delivers the simulated SMS message to `test_sms_inbox/last_sms.txt`.
  - `TWILIO` *(live SMS)*: Set `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, and `TWILIO_FROM_NUMBER`.
  - `WEBHOOK` *(custom SMS HTTP API)*: Set `OTP_WEBHOOK_URL`.

### Video Consultation & WebRTC Requirements (`VideoConsultationServlet.java`, `webrtc-room.js`)
- Uses native browser `RTCPeerConnection` with SDP Offer/Answer & ICE candidate signaling stored in memory behind authenticated Java Servlet endpoints (`/api/video/*`) and short-lived `HmacSHA256` room access tokens bound to DB `token_version` (immediately invalidated upon completion, cancellation, expiry, or failure; never stored in plain text or exposed in URLs).
- **Pre-Call Consent & Device Test**: Captures explicit informed consent (`patient_consent_accepted`) and no-recording acknowledgement, then runs a browser camera/microphone/speaker/network test (`analyser` audio meter, device selectors, speaker chime, HTTPS & connectivity check) prior to waiting-room entry.
- **TURN & HTTPS Env Configuration**: Set `MEDICARE_STUN_URL`, `MEDICARE_TURN_URL`, `MEDICARE_TURN_USERNAME`, and `MEDICARE_TURN_CREDENTIAL` in server environment variables or `db.properties` (never stored in MySQL tables or frontend JS). Browsers allow camera/microphone capture on `http://localhost:8090`, but cross-machine / LAN / production deployments **must serve MediCare over HTTPS**.
- **No-Recording Policy**: Recording is disabled by default; clinical audio/video streams are never saved automatically.

---

## 3. Build & Run Instructions

### Option A: Using `run.ps1` (Recommended on Windows)
```powershell
.\run.ps1
```

### Option B: Manual Maven Build & Launch
```powershell
mvn clean package
java -jar target/medicare-hms-1.0.0.jar
```
Then open **http://localhost:8090/** in your browser.

---

## 4. Demo Login Credentials

| Role | Username | Email | Password |
| :--- | :--- | :--- | :--- |
| **Admin** | `admin` | `admin@medicare.org` | `Admin@123` |
| **Doctor (Cardiology)** | `dr.sharma` | `sharma@medicare.org` | `Doctor@123` |
| **Doctor (General Medicine)** | `dr.patel` | `patel@medicare.org` | `Doctor@123` |
| **Patient** | `aarav` | `aarav@medicare.org` | `Patient@123` |
| **Patient** | `meera` | `meera@medicare.org` | `Patient@123` |
| **Receptionist** | `receptionist` | `receptionist@medicare.org` | `Reception@123` |
| **Blood Donor** | `rohan` | `rohan@medicare.org` | `Donor@123` |

*(You can also click any role pill on the Login page to autofill credentials, or register a new Patient or Blood Donor.)*

---

## 5. Implemented Features vs. Future Enhancements

### Implemented in Current Release
- **Authentication, CSRF & RBAC**: PBKDF2WithHmacSHA256 salted password hashing (65,536 iterations), session fixation protection, `HttpOnly` + `SameSite=Lax` session cookies with expiration, synchronized CSRF protection (`X-CSRF-Token` validated by `AuthFilter`), Content-Security-Policy (`CSP`) headers, role-based dashboards (`ADMIN`, `DOCTOR`, `PATIENT`, `DONOR`, `RECEPTIONIST`), and 2-step password reset.
- **Voice-Based Healthcare Assistant & EmergencyConnect**: Floating microphone assistant (`VoiceCommandServlet`, `VoicePreferenceServlet`) with explicit consent gate, Web Speech API + manual text fallback, animated waveform, Privacy Mode (suppressing confidential readout), strict allowlisted intents, explicit confirmation drafts before state-changing actions, Admin governance, and rapid EmergencyConnect hospital/helpline access.
- **MediCare One-ID (`MC-PAT-XXXXXXXX`)**: Cryptographically generated non-sequential patient identity unified across MediTrack, DocSlot, BloodLink, HealthCard, and EmergencyConnect, with OTP contact verification (`identity_verification`), hash-only revocable QR access tokens (`patient_qr_tokens`), staff verification endpoint, access audit logging (`patient_access_audit`), and Admin identity governance.
- **Blood Donor Availability Calendar & Smart Matching**: Donor availability scheduling (`donor_availability`) with past-date/time-window/overlap validation, privacy-preserving candidate matching (`blood_request_responses`), anti-spam notification throttling (`donor_notification_log`), donor preference & consent withdrawal controls, abuse reporting (`donor_abuse_reports`), and Admin moderation.
- **Multi-Language Healthcare Mode**: English (`en`), Tamil (`ta`), Hindi (`hi`), Telugu (`te`), and Malayalam (`ml`) UI translation bundles (`assets/translations/*.json`), Google `Noto Sans` script fonts, `LanguageManager` DOM updates, persistent DB preferences (`/api/preferences/language`), and verbatim preservation of doctor-approved clinical/prescription records.
- **MediTrack**: Medicine & multi-time schedule creation, duplicate schedule guard, date validation, daily timeline, Taken/Missed dose logging, stock decrement & low-stock refill alerts, weekly/monthly SVG adherence reports, and delete confirmation.
- **DocSlot**: ₹200 UPI checkout (Google Pay, PhonePe, Paytm, Other UPI, UPI ID/QR) with server-verified Razorpay HMAC / Test Mode states (`PENDING`, `SUCCESS`, `FAILED`, `CANCELLED`), sequential `TKN-101+` token generation, DB-level (`uq_active_doctor_slot`, `uq_doctor_date_token`) double-booking prevention, 1-hour cancellation rule issuing a one-time same-day ₹200 credit expiring at `11:59:59 PM IST`, mandatory mobile OTP-verified same-day rebooking, immutable `appointment_token_history`, 10-minute Waiting List Smart Slot Recovery cascade, **Smart Waiting Time Predictor**, **QR Smart Check-in** (`SHA-256` hashed single-use CSPRNG tokens + Receptionist check-in console + manual fallback), **Live Doctor Availability & Admin Schedule/Override**, **Smart Queue Delay Compensation** (configurable service credit excluding late patient arrivals), and **Secure WebRTC Video Consultation** (authenticated waiting room, admit/start/end, cam/mic/reconnect, and HealthCard-integrated Digital Prescriptions).

### Production Configuration Notes & Current Limitations
- Password hashing uses JDK-standard `PBKDF2WithHmacSHA256` (65,536 iterations + 16-byte CSPRNG salt) rather than Argon2id/BCrypt because offline Maven dependencies omit external hashing libraries.
- Voice speech recognition relies on browser `SpeechRecognition` / `webkitSpeechRecognition` support (Chrome/Edge online service); Firefox or restricted environments automatically fall back to manual text input.
- Local development serves HTTP on `localhost:8090` (`SameSite=Lax`, `HttpOnly` session cookies); production deployment must sit behind TLS/HTTPS with `Secure` session cookies enabled.
- Payment & SMS OTP default to `TEST_PAYMENT_MODE` and `LOCAL_FILE_INBOX` until Razorpay (`RAZORPAY_KEY_ID` / `RAZORPAY_KEY_SECRET`) and Twilio/Webhook credentials are supplied in `db.properties` or environment variables.
- WebRTC video uses Google STUN + Java Servlet polling signaling (`1.5s` poll interval); non-localhost browser testing requires HTTPS for `navigator.mediaDevices.getUserMedia`, and symmetric corporate firewalls require a dedicated TURN relay.
- Delay compensation issues a clearly labelled internal hospital service credit (not an automated bank/UPI cash refund).
- **BloodLink**: Donor search by blood group/city, consent-based contact masking, emergency blood requests, donor response tracking, and donation history.
- **HealthCard**: Digital patient health card, profile completion %, multipart report upload/download (type & 5 MB size validated), integrated records+appointments+medicines timeline, explicit patient-to-doctor authorization, and downloadable HTML summary.
- **Notifications**: Persistent database notifications with unread badge polling and mark-read controls.

### Planned Future Enhancements (Not Claimed in Current Release)
- Automated SMS/Email gateway dispatch (SMTP / Twilio) for reminders and password resets.
- HL7 FHIR / DICOM radiology viewer integration.
- Automated blood bank inventory telemetry APIs.
- *Disclaimer: MediCare archives patient-provided documents and schedules; it does not provide automated medical diagnoses or clinical treatment recommendations.*

---

## 6. Verification & Testing Checklist

1. **Login & RBAC**: Test all 4 roles (`admin`, `dr.sharma`, `aarav`, `rohan`), verify invalid password rejection, password visibility toggle, Remember Me, Forgot Password, and new Patient/Donor registration.
2. **MediTrack**: Add a medicine with start/end dates, test invalid end date (`endDate < startDate`) rejection, test duplicate medicine+time rejection, mark a dose Taken (observe stock decrement & low-stock notification), and test deletion confirmation.
3. **DocSlot**: Search doctors by specialization, select a future date, book an open slot, verify that the booked slot immediately turns disabled/unavailable to prevent double booking, and confirm/complete it from the Doctor dashboard.
4. **BloodLink**: Search donors and verify unconsented contacts remain masked; submit an Emergency blood request and respond as a Donor (`rohan`) with consent toggled.
5. **HealthCard**: Upload a `.txt`/`.pdf`/`.png` report, download it, toggle Doctor authorization for `dr.sharma`, then log in as `dr.sharma` to verify authorized access (and verify unauthorized patients remain inaccessible).
