/**
 * Front-Desk Receptionist Module: Cryptographic QR Smart Check-in & Manual Fallback Queue
 */
window.ReceptionModule = {
    qrStream: null,
    scanLoopId: null,

    stopCamera() {
        if (this.scanLoopId) { cancelAnimationFrame(this.scanLoopId); this.scanLoopId = null; }
        if (this.qrStream) {
            this.qrStream.getTracks().forEach(t => { try { t.stop(); } catch (_) {} });
            this.qrStream = null;
        }
    },

    async render(container, user) {
        this.stopCamera();
        container.innerHTML = MediAPI.loading('Loading Front Desk Check-in Console...');
        try {
            const today = new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });
            const res = await MediAPI.get(`api/reception/queue?date=${today}`);
            const queue = res.data || [];
            const checkedInCnt = queue.filter(a => a.status === 'CHECKED_IN' || a.status === 'IN_CONSULTATION' || a.status === 'COMPLETED').length;
            const pendingCnt = queue.filter(a => a.status === 'CONFIRMED' || a.status === 'WAITING').length;

            container.innerHTML = `
                <section class="exec-banner">
                    <div class="exec-banner-content">
                        <div class="exec-eyebrow"><span>Front Desk Operations</span><span>&bull;</span><span>QR Smart Check-in</span></div>
                        <h1>Receptionist Check-In &amp; Live Clinic Queue (${MediAPI.esc(today)})</h1>
                        <p>Verify cryptographic appointment QR tokens cleanly (preventing duplicates &amp; replay attacks) or perform authorized manual check-in.</p>
                    </div>
                    <div class="exec-banner-actions">
                        <button class="btn-glass-white" id="recRefreshBtn">Refresh Today Queue</button>
                    </div>
                </section>

                <section class="kpi-grid">
                    <div class="kpi-card"><div class="kpi-label">Today Appointments</div><div class="kpi-value">${queue.length}</div><div class="stat-sub">Across all clinic doctors</div></div>
                    <div class="kpi-card"><div class="kpi-label">Awaiting Check-In</div><div class="kpi-value" style="color:#0284c7;">${pendingCnt}</div><div class="stat-sub">Confirmed / Waiting</div></div>
                    <div class="kpi-card"><div class="kpi-label">Checked-In / Active</div><div class="kpi-value" style="color:#059669;">${checkedInCnt}</div><div class="stat-sub">Verified at front desk</div></div>
                    <div class="kpi-card"><div class="kpi-label">QR Security</div><div class="kpi-value" style="font-size:1.15rem;color:#0d9488;">SHA-256 + 1x Use</div><div class="stat-sub">30 scans/min rate limited</div></div>
                </section>

                <div class="grid-2">
                    <div class="card">
                        <div class="card-header">
                            <div><div class="card-title">Scan or Verify Patient QR Code</div><div class="card-subtitle">No sensitive PII stored in QR tokens; single-use SHA-256 validation</div></div>
                        </div>
                        <form id="qrScanForm" style="display:grid;gap:12px;">
                            <div>
                                <label class="field-label">QR Token Payload *</label>
                                <input type="text" id="qrPayloadInput" class="input" placeholder="Paste or scan MCQR-... token" required>
                            </div>
                            <div style="display:flex;gap:8px;flex-wrap:wrap;">
                                <button type="submit" class="btn btn-primary">Verify QR &amp; Check In</button>
                                <button type="button" class="btn btn-outline" id="toggleQrCamBtn">Use Camera Scanner</button>
                            </div>
                        </form>
                        <div id="qrCamWrap" style="display:none;margin-top:12px;">
                            <video id="qrCamVideo" autoplay playsinline style="width:100%;max-height:220px;border-radius:12px;background:#0b162c;"></video>
                            <div id="qrCamHint" style="font-size:0.76rem;color:#64748b;margin-top:4px;">Point QR code at camera...</div>
                        </div>
                        <div id="qrScanResult" style="margin-top:12px;"></div>
                    </div>

                    <div class="card">
                        <div class="card-header">
                            <div><div class="card-title">Today Clinic Check-In Queue</div><div class="card-subtitle">Use Manual Fallback Check-In if patient forgot their QR</div></div>
                        </div>
                        ${queue.length === 0 ? MediAPI.emptyState('No appointments scheduled today', 'Change date or ask patients to book in DocSlot.') : `
                            <div class="table-wrap"><table class="data-table">
                                <thead><tr><th>Appt / Token</th><th>Patient</th><th>Doctor &amp; Status</th><th>Priority / Slot</th><th>Check-In</th></tr></thead>
                                <tbody>
                                    ${queue.map(a => `
                                        <tr>
                                            <td><strong>${MediAPI.esc(a.appointmentCode)}</strong><br><span class="badge badge-blue">${MediAPI.esc(a.tokenCode)}</span></td>
                                            <td><strong>${MediAPI.esc(a.patientName)}</strong><br><span style="font-size:0.75rem;color:#64748b;">${MediAPI.esc(a.patientPhone)}</span></td>
                                            <td><strong>${MediAPI.esc(a.doctorName)}</strong><br>${MediAPI.statusBadge(a.doctorStatus)}</td>
                                            <td>${MediAPI.statusBadge(a.priority)}<br><span style="font-size:0.76rem;color:#64748b;">${MediAPI.esc(a.timeSlot)} (${MediAPI.esc(a.consultationType)})</span></td>
                                            <td>
                                                ${['CONFIRMED','WAITING'].includes(a.status)
                                                    ? `<button class="btn btn-sm btn-outline" onclick="ReceptionModule.manualCheckIn(${a.appointmentId})">Manual Check-In</button>`
                                                    : `${MediAPI.statusBadge(a.status)}${a.checkinMethod ? `<div style="font-size:0.7rem;color:#64748b;margin-top:2px;">${MediAPI.esc(a.checkinMethod)}</div>` : ''}`
                                                }
                                            </td>
                                        </tr>
                                    `).join('')}
                                </tbody>
                            </table></div>
                        `}
                    </div>
                </div>
            `;

            document.getElementById('recRefreshBtn').onclick = () => this.render(container, user);

            document.getElementById('qrScanForm').onsubmit = async (e) => {
                e.preventDefault();
                const payload = document.getElementById('qrPayloadInput').value.trim();
                const resBox = document.getElementById('qrScanResult');
                try {
                    const r = await MediAPI.post('api/reception/qr-checkin', { qrPayload: payload });
                    const d = r.data;
                    resBox.innerHTML = `<div class="pay-state-box state-SUCCESS">
                        <strong>Check-In Verified (${MediAPI.esc(d.appointmentCode)} / ${MediAPI.esc(d.tokenCode)})</strong><br>
                        Patient: <strong>${MediAPI.esc(d.patientName)}</strong> &bull; Doctor: ${MediAPI.esc(d.doctorName)}<br>
                        Priority Preserved: ${MediAPI.esc(d.priority)} &bull; Checked-in at: ${MediAPI.esc(d.checkedInAt)}
                    </div>`;
                    MediAPI.toast('QR Check-in verified!', 'success');
                    document.getElementById('qrPayloadInput').value = '';
                    setTimeout(() => this.render(container, user), 1200);
                } catch (err) {
                    resBox.innerHTML = `<div class="pay-state-box state-FAILED"><strong>Rejected:</strong> ${MediAPI.esc(err.message)}</div>`;
                    MediAPI.toast(err.message, 'error');
                }
            };

            document.getElementById('toggleQrCamBtn').onclick = () => this.startCameraScanner();
        } catch (err) {
            container.innerHTML = `<div class="card">${MediAPI.emptyState('Reception Console Error', err.message)}</div>`;
        }
    },

    async startCameraScanner() {
        const wrap = document.getElementById('qrCamWrap');
        const video = document.getElementById('qrCamVideo');
        const hint = document.getElementById('qrCamHint');
        if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
            MediAPI.toast('Camera API unavailable; paste QR payload manually.', 'error');
            return;
        }
        wrap.style.display = 'block';
        try {
            this.qrStream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } });
            video.srcObject = this.qrStream;
            if ('BarcodeDetector' in window) {
                const detector = new BarcodeDetector({ formats: ['qr_code'] });
                const scan = async () => {
                    if (!this.qrStream) return;
                    try {
                        const codes = await detector.detect(video);
                        if (codes.length > 0 && codes[0].rawValue) {
                            document.getElementById('qrPayloadInput').value = codes[0].rawValue;
                            this.stopCamera();
                            wrap.style.display = 'none';
                            document.getElementById('qrScanForm').requestSubmit();
                            return;
                        }
                    } catch (_) {}
                    this.scanLoopId = requestAnimationFrame(scan);
                };
                this.scanLoopId = requestAnimationFrame(scan);
            } else {
                hint.textContent = 'Browser BarcodeDetector not supported; copy/paste QR payload above.';
            }
        } catch (err) {
            hint.textContent = 'Camera permission denied (' + err.name + '). Use manual QR token input.';
        }
    },

    async manualCheckIn(appointmentId) {
        try {
            const r = await MediAPI.post('api/reception/manual-checkin', { appointmentId });
            MediAPI.toast(`Checked in ${r.data.appointmentCode} (Manual Fallback).`, 'success');
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    }
};
