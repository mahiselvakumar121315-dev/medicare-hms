package com.medicare.servlet;

import com.medicare.config.DBConfig;
import com.medicare.dao.AppointmentDAO;
import com.medicare.dao.DoctorDAO;
import com.medicare.dao.SmartQueueDAO;
import com.medicare.dao.VideoConsultationDAO;
import com.medicare.service.OtpProviderService;
import com.medicare.service.PaymentGatewayService;
import com.medicare.util.JsonUtil;
import com.medicare.util.ValidationUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;

/**
 * Module 2: DocSlot – Paid Appointment Booking (₹200 UPI Gateway / Test Mode),
 * Live Queue Tracker (TKN-101+), 1-Hour Cancellation & Same-Day OTP-Verified Rebooking Credit,
 * and Smart Slot Recovery.
 */
public class DocSlotServlet extends HttpServlet {
    private final DoctorDAO doctorDAO = new DoctorDAO();
    private final AppointmentDAO appointmentDAO = new AppointmentDAO();
    private final SmartQueueDAO smartQueueDAO = new SmartQueueDAO();
    private final VideoConsultationDAO videoDAO = new VideoConsultationDAO();
    private final PaymentGatewayService paymentService = new PaymentGatewayService();
    private final OtpProviderService otpService = new OtpProviderService();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        Integer patientId = (Integer) session.getAttribute("patientId");
        Integer doctorIdAttr = (Integer) session.getAttribute("doctorId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        try {
            if ("/doctors".equals(path)) {
                String spec = req.getParameter("specialization");
                String q = req.getParameter("q");
                String consultType = req.getParameter("consultationType");
                Boolean avail = "true".equalsIgnoreCase(req.getParameter("available")) ? Boolean.TRUE : null;
                JsonUtil.sendSuccess(resp, "Doctors loaded", doctorDAO.searchDoctors(spec, q, avail, consultType));
            } else if ("/specializations".equals(path)) {
                JsonUtil.sendSuccess(resp, "Specializations loaded", doctorDAO.listSpecializations());
            } else if ("/slots".equals(path)) {
                String docIdStr = req.getParameter("doctorId");
                String dateStr = req.getParameter("date");
                if (ValidationUtil.isBlank(docIdStr) || ValidationUtil.isBlank(dateStr)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "doctorId and date are required.");
                    return;
                }
                int doctorId = Integer.parseInt(docIdStr);
                LocalDate date = ValidationUtil.parseDate(dateStr);
                if (date == null || date.isBefore(AppointmentDAO.todayIst())) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Appointment date cannot be in the past.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Slots loaded", appointmentDAO.getAvailableSlots(doctorId, date, patientId));
            } else if ("/appointments".equals(path)) {
                if ("PATIENT".equals(role) && patientId != null) {
                    JsonUtil.sendSuccess(resp, "Patient appointments", appointmentDAO.listForPatient(patientId));
                } else if ("DOCTOR".equals(role) && doctorIdAttr != null) {
                    JsonUtil.sendSuccess(resp, "Doctor appointments", appointmentDAO.listForDoctor(doctorIdAttr));
                } else if ("ADMIN".equals(role)) {
                    JsonUtil.sendSuccess(resp, "All appointments", appointmentDAO.listAll());
                } else {
                    JsonUtil.sendSuccess(resp, "Appointments", Collections.emptyList());
                }
            } else if (path.matches("^/tracker/\\d+$")) {
                int apptId = Integer.parseInt(path.split("/")[2]);
                Integer profileId = "PATIENT".equals(role) ? patientId : ("DOCTOR".equals(role) ? doctorIdAttr : 0);
                Map<String, Object> tracker = appointmentDAO.getLiveTokenTracker(apptId, userId, role, profileId);
                if (tracker == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Appointment not found.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Live token tracker", tracker);
            } else if (path.matches("^/appointments/\\d+/cancel-preview$")) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                int apptId = Integer.parseInt(path.split("/")[2]);
                Map<String, Object> preview = appointmentDAO.getCancelPreview(apptId, patientId);
                if (preview == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Appointment not found.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Cancellation preview", preview);
            } else if ("/credits".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Rebooking credits loaded", appointmentDAO.listCreditsForPatient(patientId));
            } else if (path.matches("^/credits/\\d+/options$")) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                int creditId = Integer.parseInt(path.split("/")[2]);
                Map<String, Object> opts = appointmentDAO.getRebookOptions(creditId, patientId);
                if (opts == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Rebooking credit not found.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Rebooking options loaded", opts);
            } else if ("/waitlist".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Waiting list loaded", appointmentDAO.listWaitingListForPatient(patientId));
            } else if ("/payments".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Payments loaded", appointmentDAO.listPaymentsForPatient(patientId));
            } else if ("/token-history".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Token history loaded", appointmentDAO.listTokenHistoryForPatient(patientId));
            } else if ("/compensations".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Delay compensations loaded", smartQueueDAO.listCompensationsForPatient(patientId));
            } else if ("/prescriptions".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Prescriptions loaded", videoDAO.listPrescriptionsForPatient(patientId));
            } else if (path.matches("^/appointments/\\d+/qr$")) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only patients can display their check-in QR.");
                    return;
                }
                int apptId = Integer.parseInt(path.split("/")[2]);
                JsonUtil.sendSuccess(resp, "QR check-in payload issued", smartQueueDAO.issueDisplayQrForPatient(apptId, patientId));
            } else if (path.matches("^/appointments/\\d+/prediction$")) {
                int apptId = Integer.parseInt(path.split("/")[2]);
                Map<String, Object> pred = smartQueueDAO.getWaitPrediction(apptId);
                if (pred == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Appointment not found.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Smart waiting time prediction loaded", pred);
            } else if (path.matches("^/doctor-status/\\d+/history$")) {
                int docId = Integer.parseInt(path.split("/")[2]);
                JsonUtil.sendSuccess(resp, "Doctor status history", doctorDAO.getStatusHistory(docId));
            } else if ("/config".equals(path)) {
                Map<String, Object> cfg = new LinkedHashMap<>();
                cfg.put("gatewayMode", paymentService.getGatewayMode());
                cfg.put("otpProviderMode", otpService.getProviderMode());
                cfg.put("timezone", DBConfig.getAppZoneId().getId());
                cfg.put("todayDate", AppointmentDAO.todayIst().toString());
                cfg.put("bookingFee", AppointmentDAO.BOOKING_CHARGE_INR);
                cfg.put("videoConfig", videoDAO.getVideoConfig());
                JsonUtil.sendSuccess(resp, "DocSlot config loaded", cfg);
            } else if ("/doctor-queue".equals(path)) {
                if (!"DOCTOR".equals(role) || doctorIdAttr == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Doctor access required.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Doctor queue loaded", appointmentDAO.getDoctorQueueSummary(doctorIdAttr));
            } else if ("/availability".equals(path)) {
                Integer targetDocId = !ValidationUtil.isBlank(req.getParameter("doctorId"))
                        ? Integer.parseInt(req.getParameter("doctorId"))
                        : ("DOCTOR".equals(role) ? doctorIdAttr : null);
                if (targetDocId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "doctorId is required.");
                    return;
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("doctor", doctorDAO.findByDoctorId(targetDocId));
                data.put("windows", doctorDAO.getAvailability(targetDocId));
                JsonUtil.sendSuccess(resp, "Availability loaded", data);
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown DocSlot endpoint.");
            }
        } catch (SecurityException se) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, se.getMessage());
        } catch (IllegalStateException | IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "DocSlot database error.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        Integer patientId = (Integer) session.getAttribute("patientId");
        Integer doctorIdAttr = (Integer) session.getAttribute("doctorId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        Map<String, Object> body = JsonUtil.readJsonBody(req);

        try {
            if ("/hold".equals(path)) {
                requirePatient(role, patientId);
                Integer doctorId = ValidationUtil.intVal(body, "doctorId");
                LocalDate date = ValidationUtil.parseDate(ValidationUtil.str(body, "appointmentDate"));
                String timeSlot = ValidationUtil.str(body, "timeSlot");
                if (doctorId == null || date == null || ValidationUtil.parseTime(timeSlot) == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Valid doctor, future date, and time slot are required.");
                    return;
                }
                Map<String, Object> hold = appointmentDAO.holdSlot(patientId, doctorId, date, timeSlot.substring(0, 5));
                hold.put("gatewayMode", paymentService.getGatewayMode());
                hold.put("availableCredits", appointmentDAO.listCreditsForPatient(patientId).stream()
                        .filter(c -> "AVAILABLE".equals(c.get("creditStatus"))).toList());
                JsonUtil.sendSuccess(resp, "Slot reserved for 10 minutes pending ₹200 payment.", hold);
            } else if ("/payments/initiate".equals(path)) {
                requirePatient(role, patientId);
                Integer slotId = ValidationUtil.intVal(body, "slotId");
                String method = ValidationUtil.str(body, "paymentMethod");
                if (slotId == null || ValidationUtil.isBlank(method)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "slotId and paymentMethod are required.");
                    return;
                }
                Map<String, Object> order = paymentService.initiatePaymentOrder(patientId, slotId, method, AppointmentDAO.BOOKING_CHARGE_INR);
                JsonUtil.sendCreated(resp, "Payment initiated (" + order.get("gatewayMode") + ").", order);
            } else if ("/payments/otp/send".equals(path)) {
                requirePatient(role, patientId);
                String orderRef = ValidationUtil.str(body, "orderRef");
                String phone = ValidationUtil.str(body, "phoneNumber");
                if (ValidationUtil.isBlank(orderRef) || ValidationUtil.isBlank(phone)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "orderRef and registered phoneNumber are required.");
                    return;
                }
                Map<String, Object> sent = otpService.sendOtpForPayment(patientId, orderRef, phone);
                JsonUtil.sendSuccess(resp, "Payment OTP sent to " + sent.get("maskedPhone") + " (" + sent.get("providerMode") + ").", sent);
            } else if ("/payments/otp/verify".equals(path)) {
                requirePatient(role, patientId);
                String orderRef = ValidationUtil.str(body, "orderRef");
                String otp = ValidationUtil.str(body, "otp");
                if (ValidationUtil.isBlank(orderRef) || ValidationUtil.isBlank(otp)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "orderRef and 6-digit OTP are required.");
                    return;
                }
                otpService.verifyOtpForPayment(patientId, orderRef, otp);
                JsonUtil.sendSuccess(resp, "Mobile OTP verified! Proceed to authorized UPI PIN step.", Map.of("verified", true, "orderRef", orderRef));
            } else if ("/payments/verify".equals(path)) {
                requirePatient(role, patientId);
                String orderRef = ValidationUtil.str(body, "orderRef");
                String outcome = ValidationUtil.str(body, "outcome");
                String gwPayId = ValidationUtil.str(body, "gatewayPaymentId");
                String gwSig = ValidationUtil.str(body, "gatewaySignature");
                if (ValidationUtil.isBlank(orderRef)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "orderRef is required.");
                    return;
                }
                Map<String, Object> result = paymentService.verifyPaymentResult(patientId, orderRef, outcome, gwPayId, gwSig);
                String st = String.valueOf(result.get("paymentStatus"));
                String msg = "SUCCESS".equals(st) ? "₹200 payment verified successfully."
                        : ("CANCELLED".equals(st) ? "Payment cancelled by user. You may retry." : "Payment failed at UPI gateway. Please retry.");
                JsonUtil.sendSuccess(resp, msg, result);
            } else if ("/otp/send".equals(path)) {
                requirePatient(role, patientId);
                Integer creditId = ValidationUtil.intVal(body, "creditId");
                String phone = ValidationUtil.str(body, "phoneNumber");
                if (creditId == null || ValidationUtil.isBlank(phone)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "creditId and registered phoneNumber are required.");
                    return;
                }
                Map<String, Object> sent = otpService.sendOtpForRebooking(patientId, creditId, phone);
                JsonUtil.sendSuccess(resp, "OTP sent to " + sent.get("maskedPhone") + " (" + sent.get("providerMode") + ").", sent);
            } else if ("/otp/verify".equals(path)) {
                requirePatient(role, patientId);
                Integer creditId = ValidationUtil.intVal(body, "creditId");
                String otp = ValidationUtil.str(body, "otp");
                if (creditId == null || ValidationUtil.isBlank(otp)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "creditId and 6-digit OTP are required.");
                    return;
                }
                otpService.verifyOtpForRebooking(patientId, creditId, otp);
                JsonUtil.sendSuccess(resp, "Mobile OTP verified! Loading available same-day slots.", Map.of("verified", true, "creditId", creditId));
            } else if ("/confirm-booking".equals(path)) {
                requirePatient(role, patientId);
                Integer doctorId = ValidationUtil.intVal(body, "doctorId");
                LocalDate date = ValidationUtil.parseDate(ValidationUtil.str(body, "appointmentDate"));
                String timeSlot = ValidationUtil.str(body, "timeSlot");
                String priority = ValidationUtil.str(body, "priority");
                String consultationType = ValidationUtil.str(body, "consultationType");
                String reason = ValidationUtil.str(body, "reason");
                String paymentMode = ValidationUtil.str(body, "paymentMode");
                Integer creditId = ValidationUtil.intVal(body, "creditId");
                String paymentOrderRef = ValidationUtil.str(body, "paymentOrderRef");
                Integer waitingId = ValidationUtil.intVal(body, "waitingId");

                if (doctorId == null || date == null || ValidationUtil.parseTime(timeSlot) == null || ValidationUtil.isBlank(reason)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Doctor, date, time slot, and reason are required.");
                    return;
                }
                if (ValidationUtil.isBlank(priority)) priority = "NORMAL";
                priority = priority.toUpperCase();
                if (!Set.of("NORMAL", "URGENT", "FOLLOW_UP").contains(priority)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid priority value.");
                    return;
                }
                if (ValidationUtil.isBlank(consultationType)) consultationType = "IN_PERSON";
                consultationType = consultationType.toUpperCase();
                if (!Set.of("IN_PERSON", "VIDEO").contains(consultationType)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid consultationType (IN_PERSON or VIDEO).");
                    return;
                }
                if (ValidationUtil.isBlank(paymentMode)) paymentMode = "UPI_GATEWAY";

                if (!"CREDIT".equalsIgnoreCase(paymentMode) && ValidationUtil.isBlank(paymentOrderRef)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_PAYMENT_REQUIRED,
                            "Payment verification required. Complete the ₹200 UPI payment before confirming.");
                    return;
                }

                Map<String, Object> confirmed = appointmentDAO.confirmBooking(
                        patientId, userId, doctorId, date, timeSlot.substring(0, 5), priority, reason,
                        paymentMode, creditId, consultationType, paymentOrderRef, waitingId);
                JsonUtil.sendCreated(resp, "Appointment confirmed & token generated!", confirmed);
            } else if (path.matches("^/appointments/\\d+/cancel$")) {
                int apptId = Integer.parseInt(path.split("/")[2]);
                Integer actorProfileId = "PATIENT".equals(role) ? patientId : ("DOCTOR".equals(role) ? doctorIdAttr : 0);
                Map<String, Object> res = appointmentDAO.cancelAppointment(apptId, userId, role, actorProfileId);
                JsonUtil.sendSuccess(resp, "Appointment cancelled.", res);
            } else if ("/waitlist".equals(path)) {
                requirePatient(role, patientId);
                Integer doctorId = ValidationUtil.intVal(body, "doctorId");
                LocalDate date = ValidationUtil.parseDate(ValidationUtil.str(body, "preferredDate"));
                String preferredTime = ValidationUtil.str(body, "preferredTime");
                if (doctorId == null || date == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Doctor and preferred date are required.");
                    return;
                }
                Map<String, Object> entry = appointmentDAO.joinWaitingList(patientId, doctorId, date, preferredTime);
                JsonUtil.sendCreated(resp, "Joined waiting list at position #" + entry.get("queuePosition") + ".", entry);
            } else if (path.matches("^/waitlist/\\d+/accept$")) {
                requirePatient(role, patientId);
                int waitingId = Integer.parseInt(path.split("/")[2]);
                Map<String, Object> hold = appointmentDAO.acceptWaitlistOffer(waitingId, patientId);
                hold.put("availableCredits", appointmentDAO.listCreditsForPatient(patientId).stream()
                        .filter(c -> "AVAILABLE".equals(c.get("creditStatus"))).toList());
                JsonUtil.sendSuccess(resp, "Slot offer accepted! Complete ₹200 payment or apply your credit to confirm.", hold);
            } else if (path.matches("^/waitlist/\\d+/decline$")) {
                requirePatient(role, patientId);
                int waitingId = Integer.parseInt(path.split("/")[2]);
                boolean ok = appointmentDAO.declineWaitlistOffer(waitingId, patientId);
                if (!ok) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Waiting-list entry not found.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Waiting-list entry updated and slot forwarded if applicable.", null);
            } else if (path.matches("^/doctor-queue/\\d+/action$")) {
                if (!"DOCTOR".equals(role) || doctorIdAttr == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only the assigned doctor can update queue status.");
                    return;
                }
                int apptId = Integer.parseInt(path.split("/")[2]);
                String action = ValidationUtil.str(body, "action");
                String notes = ValidationUtil.str(body, "doctorNotes");
                if (ValidationUtil.isBlank(action)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Queue action is required (START, COMPLETE, NO_SHOW).");
                    return;
                }
                boolean ok = appointmentDAO.doctorQueueAction(apptId, doctorIdAttr, userId, action, notes);
                if (!ok) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Appointment not found.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Queue updated (" + action.toUpperCase() + ").", null);
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown DocSlot endpoint.");
            }
        } catch (SecurityException se) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, se.getMessage());
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (IllegalStateException ise) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_CONFLICT, ise.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "DocSlot database error: " + e.getMessage());
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        if ("/availability".equals(path)) {
            if (!"DOCTOR".equals(role)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only doctors can update their availability.");
                return;
            }
            Integer doctorId = (Integer) session.getAttribute("doctorId");
            Map<String, Object> body = JsonUtil.readJsonBody(req);
            try {
                if (body.containsKey("isAvailable")) {
                    doctorDAO.setDoctorAvailable(doctorId, ValidationUtil.boolVal(body, "isAvailable", true));
                }
                if (body.containsKey("windows") && body.get("windows") instanceof List<?> windows) {
                    for (Object wObj : windows) {
                        if (wObj instanceof Map<?, ?> wMap) {
                            int day = Integer.parseInt(wMap.get("dayOfWeek").toString());
                            String start = wMap.get("startTime").toString().substring(0, 5);
                            String end = wMap.get("endTime").toString().substring(0, 5);
                            int duration = Integer.parseInt(wMap.get("slotDurationMinutes").toString());
                            boolean active = Boolean.parseBoolean(wMap.get("isActive").toString());
                            if (ValidationUtil.parseTime(start) == null || ValidationUtil.parseTime(end) == null
                                    || !ValidationUtil.parseTime(end).isAfter(ValidationUtil.parseTime(start))) {
                                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "End time must be after start time.");
                                return;
                            }
                            doctorDAO.upsertAvailability(doctorId, day, start, end, duration, active);
                        }
                    }
                }
                JsonUtil.sendSuccess(resp, "Doctor availability & consultation duration updated.", doctorDAO.getAvailability(doctorId));
            } catch (Exception e) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid availability configuration.");
            }
        } else if ("/doctor-status".equals(path)) {
            if (!"DOCTOR".equals(role)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only doctors can update their live availability status.");
                return;
            }
            Integer doctorId = (Integer) session.getAttribute("doctorId");
            int userId = (Integer) session.getAttribute("userId");
            Map<String, Object> body = JsonUtil.readJsonBody(req);
            String liveStatus = ValidationUtil.str(body, "liveStatus");
            Integer delayMins = ValidationUtil.intVal(body, "delayMinutes");
            String note = ValidationUtil.str(body, "statusNote");
            try {
                Map<String, Object> updated = doctorDAO.updateDoctorLiveStatus(
                        doctorId, liveStatus, delayMins != null ? delayMins : 0, note, userId, false);
                JsonUtil.sendSuccess(resp, "Live availability status updated (" + updated.get("liveStatus") + ").", updated);
            } catch (IllegalArgumentException iae) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, iae.getMessage());
            } catch (SQLException e) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to update live doctor status.");
            }
        } else {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown DocSlot endpoint.");
        }
    }

    private void requirePatient(String role, Integer patientId) {
        if (!"PATIENT".equals(role) || patientId == null) {
            throw new SecurityException("Please log in as a Patient to perform this booking action.");
        }
    }
}
