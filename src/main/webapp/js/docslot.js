/**
 * Module 2: DocSlot – Paid Appointment Booking (₹200 UPI Gateway / Test Mode),
 * Live Token Queue Tracker (TKN-101+), 1-Hour Cancellation & Same-Day 11:59:59 PM IST
 * OTP-Verified Rebooking Credits, and Smart Slot Recovery Waiting List.
 */
window.DocSlotModule = {
    activeTab: 'discover',
    filters: { specialization: 'ALL', q: '', availableOnly: false, consultationType: 'ALL' },
    trackedAppointmentId: null,
    trackerInterval: null,
    countdownInterval: null,
    gatewayMode: 'TEST_PAYMENT_MODE',

    clearTimers() {
        if (this.trackerInterval) { clearInterval(this.trackerInterval); this.trackerInterval = null; }
        if (this.countdownInterval) { clearInterval(this.countdownInterval); this.countdownInterval = null; }
    },

    todayIstStr() {
        return new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });
    },

    tomorrowIstStr() {
        return new Date(Date.now() + 86400000).toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });
    },

    upiOptions() {
        return [
            {
                id: 'GPAY',
                name: 'Google Pay',
                sub: 'GPay UPI App',
                bg: '#eef2ff',
                color: '#1d4ed8',
                svg: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none"><path d="M21.6 12.23c0-.71-.06-1.4-.18-2.05H12v3.88h5.38a4.6 4.6 0 0 1-2 3.02v2.5h3.23c1.89-1.74 2.99-4.3 2.99-7.35Z" fill="#4285F4"/><path d="M12 22c2.7 0 4.96-.9 6.61-2.42l-3.23-2.5c-.9.6-2.04.96-3.38.96-2.6 0-4.8-1.76-5.59-4.12H3.07v2.58A9.99 9.99 0 0 0 12 22Z" fill="#34A853"/><path d="M6.41 13.92A6 6 0 0 1 6.1 12c0-.66.11-1.31.31-1.92V7.5H3.07A9.99 9.99 0 0 0 2 12c0 1.61.39 3.14 1.07 4.5l3.34-2.58Z" fill="#FBBC05"/><path d="M12 5.96c1.47 0 2.79.51 3.83 1.5l2.87-2.87C16.95 2.98 14.7 2 12 2A9.99 9.99 0 0 0 3.07 7.5l3.34 2.58C7.2 7.72 9.4 5.96 12 5.96Z" fill="#EA4335"/></svg>`
            },
            {
                id: 'PHONEPE',
                name: 'PhonePe',
                sub: 'PhonePe UPI',
                bg: '#f3e8ff',
                color: '#6b21a8',
                svg: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none"><circle cx="12" cy="12" r="10" fill="#5f259f"/><text x="12" y="16" text-anchor="middle" fill="#fff" font-size="11" font-weight="800" font-family="sans-serif">Pe</text></svg>`
            },
            {
                id: 'PAYTM',
                name: 'Paytm',
                sub: 'Paytm UPI / Wallet',
                bg: '#e0f2fe',
                color: '#0369a1',
                svg: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none"><rect x="2" y="5" width="20" height="14" rx="4" fill="#002970"/><text x="12" y="14.5" text-anchor="middle" fill="#00baf2" font-size="7.5" font-weight="800" font-family="sans-serif">PAYTM</text></svg>`
            },
            {
                id: 'OTHER_UPI',
                name: 'Other UPI Apps',
                sub: 'BHIM / Amazon / Bank UPI',
                bg: '#ecfdf5',
                color: '#047857',
                svg: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#047857" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><polyline points="7 7 12 12 7 17"/><polyline points="13 7 18 12 13 17"/></svg>`
            },
            {
                id: 'UPI_QR',
                name: 'UPI ID / QR',
                sub: 'Scan QR or Collect Request',
                bg: '#fef3c7',
                color: '#b45309',
                svg: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#b45309" stroke-width="2"><rect x="3" y="3" width="7" height="7"/><rect x="14" y="3" width="7" height="7"/><rect x="3" y="14" width="7" height="7"/><path d="M14 14h3v3h-3zM17 17h4v4h-4zM14 21h2"/></svg>`
            }
        ];
    },

    async render(container, user) {
        this.clearTimers();
        container.innerHTML = MediAPI.loading('Loading DocSlot...');

        try {
            if (user.role === 'DOCTOR' && this.activeTab === 'discover') {
                this.activeTab = 'doctorqueue';
            }

            const requests = [
                MediAPI.get('api/docslot/specializations'),
                MediAPI.get(`api/docslot/doctors?specialization=${encodeURIComponent(this.filters.specialization)}&q=${encodeURIComponent(this.filters.q)}&available=${this.filters.availableOnly}&consultationType=${encodeURIComponent(this.filters.consultationType)}`),
                MediAPI.get('api/docslot/appointments'),
                MediAPI.get('api/docslot/config')
            ];
            if (user.role === 'PATIENT') {
                requests.push(MediAPI.get('api/docslot/credits'));
                requests.push(MediAPI.get('api/docslot/waitlist'));
                requests.push(MediAPI.get('api/docslot/payments'));
                requests.push(MediAPI.get('api/docslot/token-history'));
                requests.push(MediAPI.get('api/docslot/compensations'));
                requests.push(MediAPI.get('api/docslot/prescriptions'));
            }

            const results = await Promise.all(requests);
            const specs = results[0].data || [];
            const doctors = results[1].data || [];
            const appts = results[2].data || [];
            const cfg = results[3].data || {};
            this.gatewayMode = cfg.gatewayMode || 'TEST_PAYMENT_MODE';

            const credits = user.role === 'PATIENT' ? (results[4].data || []) : [];
            const waitlist = user.role === 'PATIENT' ? (results[5].data || []) : [];
            const payments = user.role === 'PATIENT' ? (results[6].data || []) : [];
            const tokenHistory = user.role === 'PATIENT' ? (results[7].data || []) : [];
            const compensations = user.role === 'PATIENT' ? (results[8].data || []) : [];
            const prescriptions = user.role === 'PATIENT' ? (results[9].data || []) : [];

            const availCredits = credits.filter(c => c.creditStatus === 'AVAILABLE');
            const usedCredits = credits.filter(c => c.creditStatus === 'USED');
            const expiredCredits = credits.filter(c => c.creditStatus === 'EXPIRED');
            const upcomingAppts = appts.filter(a => !['CANCELLED', 'COMPLETED', 'NO_SHOW'].includes(a.status));
            const cancelledAppts = appts.filter(a => a.status === 'CANCELLED');
            const activeOffers = waitlist.filter(w => w.offerStatus === 'OFFERED').length;

            if (!this.trackedAppointmentId && appts.length > 0) {
                this.trackedAppointmentId = (upcomingAppts[0] || appts[0]).appointmentId;
            }
            const activeTokenAppt = upcomingAppts[0];

            container.innerHTML = `
                <section class="exec-banner">
                    <div class="exec-banner-content">
                        <div class="exec-eyebrow">
                            <span>DocSlot Smart Booking</span>
                            <span>&bull;</span>
                            <span>Fixed Booking Fee: &#8377;200</span>
                            <span>&bull;</span>
                            <span>${MediAPI.esc(cfg.timezone || 'Asia/Kolkata')}</span>
                            ${availCredits.length > 0 ? `<span>&bull;</span><span style="color:#6ee7b7;">${availCredits.length} Same-Day Credit Active</span>` : ''}
                        </div>
                        <h1>DocSlot &ndash; UPI Payment, Live Tokens &amp; Same-Day Rebooking</h1>
                        <p>Pay &#8377;200 via GPay, PhonePe, Paytm or UPI, track live TKN queue tokens, cancel 1+ hour ahead for same-day OTP-verified free rebooking, and recover slots from Waiting List.</p>
                    </div>
                    <div class="exec-banner-actions">
                        ${user.role === 'PATIENT' && availCredits.length > 0 ? `<button class="btn-glass-white" onclick="DocSlotModule.startOtpRebooking(${availCredits[0].creditId})">Rebook Same-Day with Credit (&#8377;200)</button>` : ''}
                        ${user.role === 'PATIENT' && activeOffers > 0 ? `<button class="btn-glass-white" style="background:#fef3c7;color:#92400e;" onclick="DocSlotModule.switchTab('waitlist')">Slot Offer Waiting (${activeOffers})!</button>` : ''}
                    </div>
                </section>

                ${user.role === 'PATIENT' ? `
                    <div class="kpi-grid" style="margin-bottom:18px;">
                        <div class="kpi-card" style="background:linear-gradient(135deg,#0b162c,#0369a1);color:#fff;border:none;">
                            <div class="kpi-label" style="color:#bae6fd;">Active Appointment Token</div>
                            <div class="kpi-value" style="color:#fff;font-size:1.85rem;">${activeTokenAppt ? MediAPI.esc(activeTokenAppt.tokenCode) : 'No Active Token'}</div>
                            <div style="font-size:0.77rem;color:#e0f2fe;">${activeTokenAppt ? `${MediAPI.esc(activeTokenAppt.appointmentCode)} &bull; ${MediAPI.esc(activeTokenAppt.doctorName)}` : 'Book a slot to receive TKN'}</div>
                        </div>
                        <div class="kpi-card">
                            <div class="kpi-label">Upcoming / Cancelled</div>
                            <div class="kpi-value">${upcomingAppts.length} <span style="font-size:1rem;color:#64748b;font-weight:600;">/ ${cancelledAppts.length} Cancelled</span></div>
                            <div style="font-size:0.77rem;color:#64748b;">Cancelled tokens preserved permanently</div>
                        </div>
                        <div class="kpi-card">
                            <div class="kpi-label">Same-Day Rebooking Credits</div>
                            <div class="kpi-value" style="color:#059669;">${availCredits.length} Active</div>
                            <div style="font-size:0.77rem;color:#64748b;">${usedCredits.length} Used &bull; ${expiredCredits.length} Expired</div>
                        </div>
                        <div class="kpi-card">
                            <div class="kpi-label">Payments &amp; Rebookings</div>
                            <div class="kpi-value" style="color:#0284c7;">${payments.length} Txns</div>
                            <div style="font-size:0.77rem;color:#64748b;">${tokenHistory.length} token events archived</div>
                        </div>
                    </div>
                ` : ''}

                <div class="pill-tabs">
                    ${user.role !== 'DOCTOR' ? `<button class="pill-tab ${this.activeTab === 'discover' ? 'active' : ''}" data-dstab="discover">Find a Doctor</button>` : ''}
                    <button class="pill-tab ${this.activeTab === 'appointments' ? 'active' : ''}" data-dstab="appointments">${user.role === 'DOCTOR' ? 'All Appointments' : 'My Appointments'} (${appts.length})</button>
                    <button class="pill-tab ${this.activeTab === 'video' ? 'active' : ''}" data-dstab="video">Video Consults (${appts.filter(a => a.consultationType === 'VIDEO').length})</button>
                    ${user.role === 'PATIENT' ? `
                        <button class="pill-tab ${this.activeTab === 'tracker' ? 'active' : ''}" data-dstab="tracker">Live Token Tracker</button>
                        <button class="pill-tab ${this.activeTab === 'credits' ? 'active' : ''}" data-dstab="credits">Rebooking Credits (${availCredits.length})</button>
                        <button class="pill-tab ${this.activeTab === 'waitlist' ? 'active' : ''}" data-dstab="waitlist">Waiting List (${waitlist.length})</button>
                        <button class="pill-tab ${this.activeTab === 'benefits' ? 'active' : ''}" data-dstab="benefits">Delay Credits &amp; Rx (${compensations.filter(c => c.status === 'ISSUED').length})</button>
                        <button class="pill-tab ${this.activeTab === 'payments' ? 'active' : ''}" data-dstab="payments">Payments &amp; History (${payments.length})</button>
                    ` : ''}
                    ${user.role === 'DOCTOR' ? `
                        <button class="pill-tab ${this.activeTab === 'doctorqueue' ? 'active' : ''}" data-dstab="doctorqueue">Doctor Queue &amp; Live Status</button>
                        <button class="pill-tab ${this.activeTab === 'availability' ? 'active' : ''}" data-dstab="availability">Manage Availability &amp; Duration</button>
                    ` : ''}
                </div>

                <div id="dsBody"></div>
            `;

            container.querySelectorAll('[data-dstab]').forEach(btn => {
                btn.onclick = () => this.switchTab(btn.dataset.dstab);
            });

            switch (this.activeTab) {
                case 'discover':     return this.renderDiscover(specs, doctors, user);
                case 'appointments': return this.renderAppointments(appts, credits, user);
                case 'video':        return this.renderVideoDashboard(appts, prescriptions, cfg, user);
                case 'tracker':      return this.renderLiveTracker(appts);
                case 'credits':      return this.renderMyCredits(credits);
                case 'waitlist':     return this.renderWaitingList(waitlist, doctors);
                case 'benefits':     return this.renderBenefitsAndRx(compensations, prescriptions);
                case 'payments':     return this.renderPayments(payments, tokenHistory);
                case 'doctorqueue':  return this.renderDoctorQueue(user);
                case 'availability': return this.renderDoctorAvailability();
                default:             return this.renderDiscover(specs, doctors, user);
            }
        } catch (err) {
            container.innerHTML = `<div class="card">${MediAPI.emptyState('DocSlot Error', err.message)}</div>`;
        }
    },

    switchTab(tab) {
        this.activeTab = tab;
        this.render(document.getElementById('pageContent'), AppShell.currentUser);
    },

    /* 1 & 2. Find a Doctor + Doctor Profile */
    renderDiscover(specs, doctors, user) {
        const body = document.getElementById('dsBody');
        body.innerHTML = `
            <div class="card">
                <div class="form-grid" style="align-items:end;">
                    <div>
                        <label class="field-label">Search Doctor by Name or Department</label>
                        <input type="text" id="dsSearchInput" class="input" placeholder="e.g., Dr. Sharma, Cardiology..." value="${MediAPI.esc(this.filters.q)}">
                    </div>
                    <div>
                        <label class="field-label">Specialization</label>
                        <select id="dsSpecSelect" class="input">
                            <option value="ALL">All Specializations</option>
                            ${specs.map(s => `<option value="${MediAPI.esc(s)}" ${this.filters.specialization === s ? 'selected' : ''}>${MediAPI.esc(s)}</option>`).join('')}
                        </select>
                    </div>
                    <div>
                        <label class="field-label">Consultation Mode</label>
                        <select id="dsConsultModeSelect" class="input">
                            <option value="ALL" ${this.filters.consultationType === 'ALL' ? 'selected' : ''}>In-Person &amp; Video</option>
                            <option value="IN_PERSON" ${this.filters.consultationType === 'IN_PERSON' ? 'selected' : ''}>In-Person Clinic Only</option>
                            <option value="VIDEO" ${this.filters.consultationType === 'VIDEO' ? 'selected' : ''}>Video Consultation Only</option>
                        </select>
                    </div>
                    <div style="display:flex;align-items:center;height:42px;">
                        <label style="display:flex;align-items:center;gap:8px;font-size:0.86rem;cursor:pointer;">
                            <input type="checkbox" id="dsAvailOnly" ${this.filters.availableOnly ? 'checked' : ''}>
                            <span>Available Doctors Only</span>
                        </label>
                    </div>
                    <div><button class="btn btn-primary" style="width:100%;" id="dsFilterBtn">Search Doctors</button></div>
                </div>
            </div>

            ${doctors.length === 0 ? `<div class="card">${MediAPI.emptyState('No doctors match your search', 'Clear filters to view all specialists.')}</div>` : `
                <div class="doctor-grid">
                    ${doctors.map(doc => {
                        const liveSt = doc.liveStatus || 'AVAILABLE';
                        const bookable = doc.isAvailable && !['ON_LEAVE', 'OFFLINE'].includes(liveSt);
                        return `
                        <div class="doctor-card">
                            <div>
                                <div style="display:flex;align-items:center;justify-content:space-between;gap:10px;margin-bottom:12px;">
                                    <div style="display:flex;align-items:center;gap:12px;">
                                        <div class="avatar-circle" style="width:52px;height:52px;background:${MediAPI.esc(doc.avatarColor || '#0284c7')};font-size:1.05rem;">
                                            ${MediAPI.initials(doc.fullName)}
                                        </div>
                                        <div>
                                            <h3 style="font-size:1.06rem;color:#0f172a;">${MediAPI.esc(doc.fullName)}</h3>
                                            <span class="badge badge-blue">${MediAPI.esc(doc.specialization)}</span>
                                        </div>
                                    </div>
                                    <div style="text-align:right;">
                                        ${MediAPI.statusBadge(liveSt)}
                                        ${liveSt === 'DELAYED' && doc.delayMinutes > 0 ? `<div style="font-size:0.72rem;color:#c2410c;font-weight:700;margin-top:2px;">+${doc.delayMinutes}m delay</div>` : ''}
                                    </div>
                                </div>
                                <p style="font-size:0.82rem;color:#475569;margin-bottom:10px;">${MediAPI.esc(doc.bio || '')}</p>
                                <div style="font-size:0.8rem;color:#64748b;display:grid;gap:4px;">
                                    <div><strong>Modes:</strong> ${doc.supportsInPerson ? 'Clinic Visit' : ''}${doc.supportsInPerson && doc.supportsVideo ? ' &bull; ' : ''}${doc.supportsVideo ? 'Secure Video' : ''}</div>
                                    <div><strong>Experience:</strong> ${doc.experienceYears} yrs &bull; <strong>Rating:</strong> &#9733; ${doc.rating}</div>
                                    <div><strong>Clinic Tariff:</strong> &#8377;${doc.consultationFee || 500} &bull; ${MediAPI.esc(doc.hospitalWing || doc.department)}</div>
                                    ${doc.statusNote ? `<div style="color:#0369a1;"><strong>Status Note:</strong> ${MediAPI.esc(doc.statusNote)}</div>` : ''}
                                </div>
                            </div>
                            <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;padding-top:12px;border-top:1px solid #e2e8f0;flex-wrap:wrap;">
                                <div>
                                    <div style="font-size:0.72rem;color:#64748b;">Booking Fee</div>
                                    <strong style="font-size:1.05rem;color:#0369a1;">&#8377;200</strong>
                                </div>
                                <div style="display:flex;gap:6px;">
                                    <button class="btn btn-sm btn-outline" onclick='DocSlotModule.openDoctorProfile(${JSON.stringify(doc).replace(/'/g, "&#39;")})'>Profile</button>
                                    ${bookable
                                        ? (user.role === 'PATIENT'
                                            ? `<button class="btn btn-sm btn-primary" onclick="DocSlotModule.openSelectSlotModal(${doc.doctorId}, '${MediAPI.esc(doc.fullName)}', '${MediAPI.esc(doc.specialization)}', { consultationFee: ${doc.consultationFee || 500}, supportsInPerson: ${Boolean(doc.supportsInPerson)}, supportsVideo: ${Boolean(doc.supportsVideo)} })">Book &#8377;200</button>`
                                            : `<span class="badge badge-green">Open</span>`)
                                        : `<span class="badge badge-gray">Unavailable</span>`
                                    }
                                </div>
                            </div>
                        </div>
                    `;
                    }).join('')}
                </div>
            `}
        `;

        const applyFilters = () => {
            this.filters.q = document.getElementById('dsSearchInput').value.trim();
            this.filters.specialization = document.getElementById('dsSpecSelect').value;
            this.filters.consultationType = document.getElementById('dsConsultModeSelect').value;
            this.filters.availableOnly = document.getElementById('dsAvailOnly').checked;
            this.render(document.getElementById('pageContent'), user);
        };
        document.getElementById('dsFilterBtn').onclick = applyFilters;
        document.getElementById('dsSearchInput').onkeydown = (e) => { if (e.key === 'Enter') applyFilters(); };
    },

    openDoctorProfile(doc) {
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:flex-start;margin-bottom:14px;">
                <div style="display:flex;align-items:center;gap:14px;">
                    <div class="avatar-circle" style="width:58px;height:58px;background:${MediAPI.esc(doc.avatarColor || '#0284c7')};font-size:1.2rem;">${MediAPI.initials(doc.fullName)}</div>
                    <div>
                        <h3>${MediAPI.esc(doc.fullName)}</h3>
                        <span class="badge badge-blue">${MediAPI.esc(doc.specialization)}</span>
                        <span class="badge ${doc.isAvailable ? 'badge-green' : 'badge-gray'}">${doc.isAvailable ? 'Accepting Patients' : 'Unavailable'}</span>
                    </div>
                </div>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <div style="display:grid;gap:10px;font-size:0.88rem;color:#334155;margin-bottom:18px;">
                <p>${MediAPI.esc(doc.bio || '')}</p>
                <div style="padding:12px;border-radius:12px;background:#f8fafc;border:1px solid #e2e8f0;display:grid;gap:6px;">
                    <div><strong>Qualification:</strong> ${MediAPI.esc(doc.qualification)}</div>
                    <div><strong>Department:</strong> ${MediAPI.esc(doc.department)} &bull; ${MediAPI.esc(doc.hospitalWing)}</div>
                    <div><strong>Clinical Experience:</strong> ${doc.experienceYears} years &bull; Rating &#9733; ${doc.rating}</div>
                    <div><strong>Clinic Consultation Fee:</strong> &#8377;${doc.consultationFee || 500}</div>
                    <div><strong>Online Booking Charge:</strong> <strong style="color:#0369a1;">&#8377;200</strong> (1-hour cancellation eligible for same-day credit)</div>
                </div>
            </div>
            <div style="display:flex;justify-content:flex-end;gap:10px;">
                <button class="btn btn-outline" onclick="MediAPI.closeModal()">Close</button>
                ${AppShell.currentUser.role === 'PATIENT' && doc.isAvailable ? `<button class="btn btn-primary" onclick="MediAPI.closeModal();DocSlotModule.openSelectSlotModal(${doc.doctorId}, '${MediAPI.esc(doc.fullName)}', '${MediAPI.esc(doc.specialization)}', { consultationFee: ${doc.consultationFee || 500} })">Select Date &amp; Slot</button>` : ''}
            </div>
        `);
    },

    /* 3. Select Date & Time Slot */
    async openSelectSlotModal(doctorId, doctorName, spec, prefill = {}) {
        const today = this.todayIstStr();
        const tomorrow = this.tomorrowIstStr();
        const initDate = prefill.date || today;
        const consultFee = prefill.consultationFee || 500;

        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <div>
                    <h3>Select Appointment Slot</h3>
                    <div style="font-size:0.83rem;color:#64748b;">${MediAPI.esc(doctorName)} &bull; ${MediAPI.esc(spec)}</div>
                </div>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <form id="selectSlotForm" style="display:flex;flex-direction:column;gap:14px;">
                <div class="form-grid">
                    <div>
                        <label class="field-label">Appointment Date *</label>
                        <input type="date" id="dsBookDate" class="input" min="${today}" value="${initDate}" required>
                    </div>
                    <div>
                        <label class="field-label">Consultation Type *</label>
                        <select id="dsBookConsultType" class="input">
                            ${prefill.supportsInPerson !== false ? '<option value="IN_PERSON">In-Person Clinic Consultation</option>' : ''}
                            ${prefill.supportsVideo !== false ? '<option value="VIDEO">Secure Video Consultation</option>' : ''}
                        </select>
                    </div>
                    <div>
                        <label class="field-label">Priority</label>
                        <select id="dsBookPriority" class="input">
                            <option value="NORMAL">Normal Consultation</option>
                            <option value="FOLLOW_UP">Follow-Up Visit</option>
                            <option value="URGENT">Urgent Care</option>
                        </select>
                    </div>
                </div>
                <div>
                    <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px;">
                        <label class="field-label" style="margin:0;">Available Time Slots * (Live from MySQL)</label>
                        <button type="button" class="btn btn-sm btn-outline" id="dsJoinWaitlistQuickBtn">Slot Full? Join Waiting List</button>
                    </div>
                    <div id="dsBookSlotGrid" class="slot-grid"></div>
                    <input type="hidden" id="dsBookSelectedSlot" required>
                </div>
                <div>
                    <label class="field-label">Reason for Visit *</label>
                    <textarea id="dsBookReason" class="input" placeholder="Describe symptoms or consultation purpose..." required>${MediAPI.esc(prefill.reason || '')}</textarea>
                </div>
                <div style="padding:12px 14px;border-radius:12px;background:#f0f9ff;border:1px solid #bae6fd;display:grid;gap:4px;font-size:0.84rem;">
                    <div style="display:flex;justify-content:space-between;"><span>Doctor Consultation Fee (Clinic Reference):</span><strong>&#8377;${consultFee}</strong></div>
                    <div style="display:flex;justify-content:space-between;"><span>DocSlot Booking Fee:</span><strong>&#8377;200</strong></div>
                    <div style="display:flex;justify-content:space-between;border-top:1px dashed #7dd3fc;padding-top:4px;color:#0369a1;font-size:0.95rem;">
                        <strong>Total Payable Now (UPI):</strong><strong>&#8377;200</strong>
                    </div>
                </div>
                <div style="display:flex;justify-content:flex-end;gap:10px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-primary">Proceed to UPI Checkout &rarr;</button>
                </div>
            </form>
        `);

        const loadSlots = async () => {
            const dateVal = document.getElementById('dsBookDate').value;
            const grid = document.getElementById('dsBookSlotGrid');
            document.getElementById('dsBookSelectedSlot').value = '';
            if (!dateVal || dateVal < today) {
                grid.innerHTML = '<div style="grid-column:1/-1;color:#e11d48;font-size:0.84rem;">Appointment date cannot be in the past.</div>';
                return;
            }
            grid.innerHTML = '<div style="grid-column:1/-1;font-size:0.84rem;color:#64748b;">Checking real-time slot availability...</div>';
            try {
                const res = await MediAPI.get(`api/docslot/slots?doctorId=${doctorId}&date=${dateVal}`);
                const slots = res.data || [];
                if (slots.length === 0) {
                    grid.innerHTML = `<div style="grid-column:1/-1;color:#64748b;font-size:0.84rem;">No open slots on ${dateVal}. Try ${tomorrow} or join the waiting list.</div>`;
                    return;
                }
                grid.innerHTML = slots.map(s => `
                    <button type="button" class="slot-btn" ${!s.available ? 'disabled' : ''} data-slot="${MediAPI.esc(s.time)}" title="${s.booked ? 'Booked' : (s.reserved ? 'Temporarily Reserved' : 'Available')}">
                        ${MediAPI.esc(s.time)}
                    </button>
                `).join('');
                grid.querySelectorAll('.slot-btn:not(:disabled)').forEach(btn => {
                    btn.onclick = () => {
                        grid.querySelectorAll('.slot-btn').forEach(b => b.classList.remove('selected'));
                        btn.classList.add('selected');
                        document.getElementById('dsBookSelectedSlot').value = btn.dataset.slot;
                    };
                });
            } catch (err) {
                grid.innerHTML = `<div style="grid-column:1/-1;color:#e11d48;font-size:0.84rem;">${MediAPI.esc(err.message)}</div>`;
            }
        };

        document.getElementById('dsBookDate').addEventListener('change', loadSlots);
        loadSlots();

        document.getElementById('dsJoinWaitlistQuickBtn').onclick = async () => {
            const dVal = document.getElementById('dsBookDate').value;
            try {
                const res = await MediAPI.post('api/docslot/waitlist', { doctorId, preferredDate: dVal, preferredTime: 'ANY' });
                MediAPI.closeModal();
                MediAPI.toast(`Added to Waiting List (Position #${res.data.queuePosition}).`, 'success');
                this.switchTab('waitlist');
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };

        document.getElementById('selectSlotForm').onsubmit = async (e) => {
            e.preventDefault();
            const appointmentDate = document.getElementById('dsBookDate').value;
            const timeSlot = document.getElementById('dsBookSelectedSlot').value;
            const consultationType = document.getElementById('dsBookConsultType').value;
            const priority = document.getElementById('dsBookPriority').value;
            const reason = document.getElementById('dsBookReason').value.trim();

            if (!timeSlot) { MediAPI.toast('Please select an available time slot.', 'error'); return; }
            if (!reason) { MediAPI.toast('Please describe your reason for visit.', 'error'); return; }

            try {
                const holdRes = await MediAPI.post('api/docslot/hold', { doctorId, appointmentDate, timeSlot });
                this.openPaymentModal({
                    ...holdRes.data,
                    consultationType,
                    priority,
                    reason
                });
            } catch (err) {
                MediAPI.toast(err.message, 'error');
                loadSlots();
            }
        };
    },

    /* 4. Module 1 & 2: Booking Summary -> Select UPI -> Phone & OTP -> Authorized App PIN -> Token */
    openPaymentModal(ctx) {
        let selectedMethod = 'GPAY';
        let activeOrderRef = null;
        let payStep = 'SELECT_UPI'; // SELECT_UPI | PHONE_OTP | ENTER_PIN | FAILED | CANCELLED
        let otpSent = false;
        let maskedPhone = '';
        let otpProviderMode = '';
        let lastFailureReason = '';
        const upis = this.upiOptions();
        const gwMode = ctx.gatewayMode || this.gatewayMode || 'TEST_PAYMENT_MODE';

        const activeUpiMeta = () => upis.find(u => u.id === selectedMethod) || upis[0];

        const renderBody = () => {
            const um = activeUpiMeta();
            const stepIdx = payStep === 'SELECT_UPI' || payStep === 'FAILED' || payStep === 'CANCELLED' ? 1 : (payStep === 'PHONE_OTP' ? 2 : 3);

            MediAPI.showModal(`
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                    <div>
                        <h3>Booking Summary &amp; UPI Verification</h3>
                        <div style="font-size:0.79rem;color:#64748b;">Slot held 10 mins &bull; Mode: <strong>${MediAPI.esc(gwMode)}</strong></div>
                    </div>
                    <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
                </div>

                <div class="otp-steps-bar">
                    <div class="otp-step-pill ${stepIdx === 1 ? 'active' : 'done'}">1. UPI Option</div>
                    <div class="otp-step-pill ${stepIdx === 2 ? 'active' : (stepIdx > 2 ? 'done' : '')}">2. Phone &amp; OTP</div>
                    <div class="otp-step-pill ${stepIdx === 3 ? 'active' : ''}">3. Enter PIN</div>
                    <div class="otp-step-pill">4. Get Token</div>
                </div>

                <div style="padding:12px 14px;border-radius:14px;background:#f8fafc;border:1px solid #e2e8f0;margin-bottom:12px;font-size:0.84rem;display:grid;gap:4px;">
                    <div><strong>Doctor:</strong> ${MediAPI.esc(ctx.doctorName)} (${MediAPI.esc(ctx.specialization)})</div>
                    <div><strong>Date &amp; Slot:</strong> ${MediAPI.esc(ctx.appointmentDate)} at <strong>${MediAPI.esc(ctx.timeSlot)}</strong></div>
                    <div style="display:flex;justify-content:space-between;border-top:1px dashed #cbd5e1;padding-top:6px;margin-top:2px;">
                        <span>Consultation Fee (Clinic Tariff):</span><span>&#8377;${ctx.consultationFee || 500}</span>
                    </div>
                    <div style="display:flex;justify-content:space-between;color:#0369a1;font-size:1rem;">
                        <strong>Total Payable Now (Booking Fee):</strong><strong>&#8377;200</strong>
                    </div>
                </div>

                ${payStep === 'SELECT_UPI' || payStep === 'FAILED' || payStep === 'CANCELLED' ? `
                    ${payStep === 'FAILED' || payStep === 'CANCELLED' ? `
                        <div class="pay-state-box state-${payStep}">
                            <strong>${payStep === 'FAILED' ? 'Payment Failed' : 'Payment Cancelled'}</strong> (${MediAPI.esc(activeOrderRef || '')})<br>
                            <span>${MediAPI.esc(lastFailureReason || 'Transaction did not complete. Click any UPI option below to retry ₹200 payment.')}</span>
                        </div>
                    ` : ''}
                    <label class="field-label">Click a UPI Payment Option to Start Verification *</label>
                    <div class="upi-grid">
                        ${upis.map(u => `
                            <button type="button" class="upi-card ${selectedMethod === u.id ? 'selected' : ''}" data-upimethod="${u.id}">
                                <span class="upi-logo" style="background:${u.bg};color:${u.color};">${u.svg}</span>
                                <span>
                                    <div class="upi-name">${MediAPI.esc(u.name)}</div>
                                    <div class="upi-sub">${MediAPI.esc(u.sub)}</div>
                                </span>
                            </button>
                        `).join('')}
                    </div>
                    <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;">
                        <span style="font-size:0.76rem;color:#64748b;">Clicking an option starts Phone + OTP verification before PIN entry.</span>
                        <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Close</button>
                    </div>
                ` : ''}

                ${payStep === 'PHONE_OTP' ? `
                    <div class="pay-state-box" style="display:flex;align-items:center;justify-content:space-between;gap:10px;">
                        <div style="display:flex;align-items:center;gap:10px;">
                            <span class="upi-logo" style="background:${um.bg};color:${um.color};">${um.svg}</span>
                            <div>
                                <strong>${MediAPI.esc(um.name)} Selected</strong> &bull; <code>${MediAPI.esc(activeOrderRef)}</code><br>
                                <span style="font-size:0.76rem;color:#475569;">${selectedMethod === 'UPI_QR' ? 'Merchant UPI: medicare.hms@upi • ' : ''}Verify your registered mobile number &amp; OTP to continue.</span>
                            </div>
                        </div>
                        ${MediAPI.statusBadge('PENDING')}
                    </div>

                    ${!otpSent ? `
                        <form id="payOtpSendForm" style="display:grid;gap:12px;">
                            <div>
                                <label class="field-label">Registered Mobile Number *</label>
                                <input type="text" id="payOtpPhoneInput" class="input" placeholder="e.g., +1-555-0201" value="${MediAPI.esc(AppShell.currentUser.phone || '')}" required>
                            </div>
                            <div style="display:flex;justify-content:space-between;gap:10px;">
                                <button type="button" class="btn btn-outline" id="backToUpiBtn">&larr; Change UPI App</button>
                                <button type="submit" class="btn btn-primary" id="paySendOtpBtn">Send Verification OTP &rarr;</button>
                            </div>
                        </form>
                    ` : `
                        <form id="payOtpVerifyForm" style="display:grid;gap:12px;">
                            <div style="padding:10px 12px;border-radius:10px;background:#ecfdf5;border:1px solid #a7f3d0;font-size:0.81rem;color:#065f46;">
                                6-digit OTP sent to <strong>${MediAPI.esc(maskedPhone)}</strong> via <strong>${MediAPI.esc(otpProviderMode)}</strong>${otpProviderMode === 'LOCAL_FILE_INBOX' ? ' (saved to <code>test_sms_inbox/last_sms.txt</code>)' : ''}.
                            </div>
                            <div>
                                <label class="field-label">Enter 6-Digit Verification OTP *</label>
                                <input type="text" id="payOtpCodeInput" class="input" maxlength="6" pattern="\\d{6}" placeholder="Enter 6-digit OTP" required>
                            </div>
                            <div style="display:flex;justify-content:space-between;gap:10px;">
                                <button type="button" class="btn btn-sm btn-outline" id="resendPayOtpBtn">Resend / Edit Phone</button>
                                <button type="submit" class="btn btn-primary" id="payVerifyOtpBtn">Verify OTP &amp; Proceed to PIN &rarr;</button>
                            </div>
                        </form>
                    `}
                ` : ''}

                ${payStep === 'ENTER_PIN' ? `
                    <div class="pin-pad-sheet">
                        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;">
                            <div style="display:flex;align-items:center;gap:10px;">
                                <span class="upi-logo" style="background:${um.bg};color:${um.color};">${um.svg}</span>
                                <div>
                                    <div style="font-weight:800;color:#0f172a;">${MediAPI.esc(um.name)} &ndash; Authorized App Simulator</div>
                                    <div style="font-size:0.75rem;color:#64748b;">Paying <strong>&#8377;200.00</strong> to MediCare HMS &bull; Ref: <code>${MediAPI.esc(activeOrderRef)}</code></div>
                                </div>
                            </div>
                            <span class="badge badge-green">OTP Verified</span>
                        </div>
                        <div style="padding:9px 11px;border-radius:10px;background:#fffbeb;border:1px solid #fde68a;font-size:0.75rem;color:#92400e;margin-bottom:12px;">
                            <strong>Test Mode Security Notice:</strong> Enter a 4- or 6-digit <strong>demo PIN</strong> (e.g. <code>1234</code>). Never enter your real bank UPI PIN — this demo PIN stays in the browser simulator and is never transmitted or saved in MySQL.
                        </div>
                        <form id="pinAuthorizeForm" style="display:grid;gap:12px;">
                            <div>
                                <label class="field-label">Enter 4 or 6-Digit Demo UPI PIN *</label>
                                <div style="display:flex;gap:8px;align-items:center;">
                                    <input type="password" id="payDemoPinInput" class="input" inputmode="numeric" maxlength="6" placeholder="•••• (4 or 6 digits)" style="letter-spacing:0.35em;font-size:1.1rem;font-weight:800;text-align:center;" required>
                                    <button type="button" class="btn btn-sm btn-outline" id="toggleDemoPinBtn">Show</button>
                                </div>
                            </div>
                            <div style="display:flex;justify-content:space-between;gap:8px;flex-wrap:wrap;padding-top:4px;">
                                <div style="display:flex;gap:8px;">
                                    <button type="button" class="btn btn-sm btn-outline" style="color:#be123c;border-color:#fda4af;" id="simFailBtn">Simulate Failed</button>
                                    <button type="button" class="btn btn-sm btn-outline" id="simCancelBtn">Cancel Payment</button>
                                </div>
                                <button type="submit" class="btn btn-primary" id="verifyPinAndConfirmBtn">Verify PIN &amp; Generate Token &rarr;</button>
                            </div>
                        </form>
                    </div>
                ` : ''}
            `);

            // Step 1: Clicking a UPI option immediately initiates the PENDING payment order & enters Step 2 (Phone & OTP)
            document.querySelectorAll('.upi-card[data-upimethod]').forEach(card => {
                card.onclick = async () => {
                    selectedMethod = card.dataset.upimethod;
                    card.style.opacity = '0.7';
                    try {
                        const res = await MediAPI.post('api/docslot/payments/initiate', {
                            slotId: ctx.slotId,
                            paymentMethod: selectedMethod
                        });
                        activeOrderRef = res.data.orderRef;
                        otpSent = false;
                        lastFailureReason = '';
                        payStep = 'PHONE_OTP';
                        MediAPI.toast(`${activeUpiMeta().name} selected (${activeOrderRef}). Verify mobile & OTP.`, 'info');
                        renderBody();
                    } catch (err) {
                        MediAPI.toast(err.message, 'error');
                        card.style.opacity = '1';
                    }
                };
            });

            // Step 2: Back to UPI / Send OTP / Verify OTP
            const backBtn = document.getElementById('backToUpiBtn');
            if (backBtn) backBtn.onclick = () => { payStep = 'SELECT_UPI'; otpSent = false; renderBody(); };

            const resendBtn = document.getElementById('resendPayOtpBtn');
            if (resendBtn) resendBtn.onclick = () => { otpSent = false; renderBody(); };

            const sendForm = document.getElementById('payOtpSendForm');
            if (sendForm) {
                sendForm.onsubmit = async (e) => {
                    e.preventDefault();
                    const phoneNumber = document.getElementById('payOtpPhoneInput').value.trim();
                    const btn = document.getElementById('paySendOtpBtn');
                    btn.disabled = true;
                    btn.textContent = 'Sending OTP...';
                    try {
                        const res = await MediAPI.post('api/docslot/payments/otp/send', {
                            orderRef: activeOrderRef,
                            phoneNumber
                        });
                        maskedPhone = res.data.maskedPhone;
                        otpProviderMode = res.data.providerMode;
                        otpSent = true;
                        MediAPI.toast('OTP sent to ' + maskedPhone, 'success');
                        renderBody();
                    } catch (err) {
                        MediAPI.toast(err.message, 'error');
                        btn.disabled = false;
                        btn.textContent = 'Send Verification OTP →';
                    }
                };
            }

            const verifyForm = document.getElementById('payOtpVerifyForm');
            if (verifyForm) {
                verifyForm.onsubmit = async (e) => {
                    e.preventDefault();
                    const otp = document.getElementById('payOtpCodeInput').value.trim();
                    const btn = document.getElementById('payVerifyOtpBtn');
                    btn.disabled = true;
                    btn.textContent = 'Verifying OTP...';
                    try {
                        await MediAPI.post('api/docslot/payments/otp/verify', {
                            orderRef: activeOrderRef,
                            otp
                        });
                        MediAPI.toast('Mobile OTP verified! Enter UPI demo PIN to generate token.', 'success');
                        payStep = 'ENTER_PIN';
                        renderBody();
                    } catch (err) {
                        MediAPI.toast(err.message, 'error');
                        btn.disabled = false;
                        btn.textContent = 'Verify OTP & Proceed to PIN →';
                    }
                };
            }

            // Step 3: Demo PIN validation (never sent to backend) -> Server Verify -> Confirm Booking & Issue Token
            const togglePin = document.getElementById('toggleDemoPinBtn');
            const pinInp = document.getElementById('payDemoPinInput');
            if (togglePin && pinInp) {
                togglePin.onclick = () => {
                    const isPwd = pinInp.type === 'password';
                    pinInp.type = isPwd ? 'text' : 'password';
                    togglePin.textContent = isPwd ? 'Hide' : 'Show';
                };
            }

            const handleOutcome = async (outcome) => {
                try {
                    const verRes = await MediAPI.post('api/docslot/payments/verify', {
                        orderRef: activeOrderRef,
                        outcome
                    });
                    const payData = verRes.data;
                    if (payData.paymentStatus === 'SUCCESS') {
                        const confRes = await MediAPI.post('api/docslot/confirm-booking', {
                            slotId: ctx.slotId,
                            doctorId: ctx.doctorId,
                            appointmentDate: ctx.appointmentDate,
                            timeSlot: ctx.timeSlot,
                            priority: ctx.priority || 'NORMAL',
                            consultationType: ctx.consultationType || 'IN_PERSON',
                            reason: ctx.reason || 'Consultation',
                            paymentMode: gwMode === 'RAZORPAY' ? 'RAZORPAY' : 'UPI_GATEWAY',
                            paymentOrderRef: activeOrderRef,
                            waitingId: ctx.waitingId || null
                        });
                        AppShell.refreshNotifications();
                        this.openConfirmationModal(confRes.data);
                    } else {
                        payStep = payData.paymentStatus;
                        lastFailureReason = payData.failureReason || 'Payment not completed.';
                        MediAPI.toast(lastFailureReason, 'error');
                        renderBody();
                    }
                } catch (err) {
                    MediAPI.toast(err.message, 'error');
                }
            };

            const pinForm = document.getElementById('pinAuthorizeForm');
            if (pinForm) {
                pinForm.onsubmit = async (e) => {
                    e.preventDefault();
                    const pinVal = (document.getElementById('payDemoPinInput').value || '').trim();
                    if (!/^\d{4}(\d{2})?$/.test(pinVal)) {
                        MediAPI.toast('Enter a valid 4-digit or 6-digit demo PIN.', 'error');
                        return;
                    }
                    document.getElementById('payDemoPinInput').value = '';
                    const btn = document.getElementById('verifyPinAndConfirmBtn');
                    btn.disabled = true;
                    btn.textContent = 'Confirming & Issuing Token...';
                    await handleOutcome('SUCCESS');
                    if (btn && document.body.contains(btn)) {
                        btn.disabled = false;
                        btn.textContent = 'Verify PIN & Generate Token →';
                    }
                };
            }

            const simFail = document.getElementById('simFailBtn');
            const simCancel = document.getElementById('simCancelBtn');
            if (simFail) simFail.onclick = () => handleOutcome('FAILED');
            if (simCancel) simCancel.onclick = () => handleOutcome('CANCELLED');
        };

        renderBody();
    },

    /* 5. Module 3: Booking Confirmation Modal */
    openConfirmationModal(c) {
        this.trackedAppointmentId = c.appointmentId;
        const paidLabel = c.paymentStatus === 'CREDIT_APPLIED'
            ? '₹0 Paid (₹200 Same-Day Rebooking Credit Applied)'
            : '₹200 — Payment Successful';

        MediAPI.showModal(`
            <div style="text-align:center;padding:8px 0;">
                <div style="width:62px;height:62px;border-radius:50%;background:#dcfce7;color:#15803d;display:grid;place-items:center;margin:0 auto 14px;">
                    <svg width="32" height="32" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6"><polyline points="20 6 9 17 4 12"/></svg>
                </div>
                <h2 style="margin-bottom:4px;color:#0f172a;">Appointment Confirmed!</h2>
                <p style="font-size:0.86rem;color:#64748b;margin-bottom:16px;">Saved to MySQL with unique Appointment ID &amp; Token Number.</p>

                <div style="text-align:left;padding:16px;border-radius:16px;background:#f8fafc;border:1px solid #e2e8f0;display:grid;gap:8px;font-size:0.86rem;margin-bottom:18px;">
                    <div style="display:flex;justify-content:space-between;"><span>Patient Name:</span><strong>${MediAPI.esc(c.patientName || AppShell.currentUser.fullName)}</strong></div>
                    <div style="display:flex;justify-content:space-between;"><span>Doctor Name:</span><strong>${MediAPI.esc(c.doctorName)}</strong></div>
                    <div style="display:flex;justify-content:space-between;"><span>Appointment ID:</span><strong>${MediAPI.esc(c.appointmentCode || ('APP-' + (1000 + c.appointmentId)))}</strong></div>
                    <div style="display:flex;justify-content:space-between;"><span>Token Number:</span><strong style="font-size:1.15rem;color:#0284c7;">${MediAPI.esc(c.tokenCode || ('TKN-' + c.tokenFormatted))}</strong></div>
                    <div style="display:flex;justify-content:space-between;"><span>Appointment Date &amp; Time:</span><strong>${MediAPI.esc(c.appointmentDate)} at ${MediAPI.esc(c.timeSlot)}</strong></div>
                    <div style="display:flex;justify-content:space-between;"><span>Consultation Mode:</span>${MediAPI.statusBadge(c.consultationType || 'IN_PERSON')}</div>
                    <div style="display:flex;justify-content:space-between;"><span>Payment Amount:</span><strong>${MediAPI.esc(paidLabel)}</strong></div>
                    <div style="display:flex;justify-content:space-between;"><span>Payment Status:</span>${MediAPI.statusBadge(c.paymentStatus)}</div>
                    ${c.transactionReference ? `<div style="display:flex;justify-content:space-between;"><span>Transaction Ref:</span><code>${MediAPI.esc(c.transactionReference)}</code></div>` : ''}
                    ${c.creditCode ? `<div style="display:flex;justify-content:space-between;"><span>Credit Redeemed:</span><code>${MediAPI.esc(c.creditCode)}</code></div>` : ''}
                </div>

                <div style="display:flex;justify-content:center;gap:10px;flex-wrap:wrap;">
                    <button class="btn btn-outline" onclick="MediAPI.closeModal();DocSlotModule.switchTab('appointments');">View Appointment Details</button>
                    ${(c.consultationType === 'VIDEO')
                        ? `<button class="btn btn-primary" onclick="VideoRoomModule.open(${c.appointmentId})">Enter Video Waiting Room</button>`
                        : `<button class="btn btn-outline" onclick="DocSlotModule.openQrModal(${c.appointmentId})">Display Check-in QR</button>`}
                    <button class="btn btn-primary" onclick="MediAPI.closeModal();DocSlotModule.switchTab('tracker');">Track Live Queue &rarr;</button>
                </div>
            </div>
        `);
    },

    /* 6. Live Token & Queue Tracker */
    renderLiveTracker(appts) {
        const body = document.getElementById('dsBody');
        if (appts.length === 0) {
            body.innerHTML = `<div class="card">${MediAPI.emptyState('No appointments to track', 'Book an appointment to get your live queue token.')}</div>`;
            return;
        }
        if (!this.trackedAppointmentId) this.trackedAppointmentId = appts[0].appointmentId;

        body.innerHTML = `
            <div class="card">
                <div class="card-header">
                    <div>
                        <div class="card-title">Live Token &amp; Queue Tracker</div>
                        <div class="card-subtitle">Real-time MySQL queue status &bull; Auto-refreshes every 10 seconds</div>
                    </div>
                    <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;">
                        <select id="trackerApptSelect" class="input" style="min-width:260px;">
                            ${appts.map(a => `<option value="${a.appointmentId}" ${a.appointmentId == this.trackedAppointmentId ? 'selected' : ''}>${MediAPI.esc(a.appointmentCode)} &bull; ${MediAPI.esc(a.tokenCode)} &bull; ${MediAPI.esc(a.doctorName)} (${a.appointmentDate})</option>`).join('')}
                        </select>
                        <button class="btn btn-sm btn-outline" id="trackerRefreshBtn">Refresh Now</button>
                    </div>
                </div>
                <div id="trackerCardArea">${MediAPI.loading('Loading live token queue...')}</div>
            </div>
        `;

        const loadTracker = async () => {
            const area = document.getElementById('trackerCardArea');
            if (!area) return;
            try {
                const res = await MediAPI.get(`api/docslot/tracker/${this.trackedAppointmentId}`);
                const t = res.data;
                area.innerHTML = `
                    <div class="kpi-grid" style="margin-bottom:16px;">
                        <div class="kpi-card" style="background:linear-gradient(135deg,#0b162c,#0369a1);color:#fff;border:none;">
                            <div class="kpi-label" style="color:#bae6fd;">Patient Token</div>
                            <div class="kpi-value" style="color:#fff;font-size:2.1rem;">${MediAPI.esc(t.patientTokenCode || ('TKN-' + t.patientTokenFormatted))}</div>
                            <div style="font-size:0.78rem;color:#e0f2fe;">${MediAPI.esc(t.appointmentCode || ('APP-' + (1000 + t.appointmentId)))}</div>
                        </div>
                        <div class="kpi-card">
                            <div class="kpi-label">Currently Serving</div>
                            <div class="kpi-value" style="color:#0d9488;font-size:2rem;">${MediAPI.esc(t.currentlyServingCode || t.currentlyServingFormatted)}</div>
                            <div style="font-size:0.78rem;color:#64748b;">Active consultation token</div>
                        </div>
                        <div class="kpi-card">
                            <div class="kpi-label">Patients Ahead</div>
                            <div class="kpi-value">${t.patientsAhead}</div>
                            <div style="font-size:0.78rem;color:#64748b;">In ${MediAPI.esc(t.doctorName)}'s queue</div>
                        </div>
                        <div class="kpi-card">
                            <div class="kpi-label">Smart Waiting Time Predictor</div>
                            <div class="kpi-value" style="font-size:1.65rem;">
                                ${t.predictorStatus === 'UNAVAILABLE' || t.estimatedWaitingMinutes === null
                                    ? '<span style="color:#64748b;font-size:1.15rem;">UNAVAILABLE</span>'
                                    : `${t.estimatedWaitingMinutes} <span style="font-size:0.95rem;font-weight:600;">Mins</span>`}
                            </div>
                            <div style="font-size:0.75rem;color:#64748b;">
                                ${t.usingHistoricalAvg ? `Historical avg (${t.avgConsultMinutes}m)` : `Initial estimate (${t.avgConsultMinutes || t.slotDurationMinutes}m)`}
                                ${t.delayMinutes > 0 ? ` &bull; <strong style="color:#c2410c;">+${t.delayMinutes}m delay</strong>` : ''}
                            </div>
                        </div>
                    </div>

                    <div style="padding:18px;border-radius:16px;background:#f8fafc;border:1px solid #e2e8f0;display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:14px;">
                        <div style="display:grid;gap:4px;font-size:0.86rem;">
                            <div><strong>Doctor:</strong> ${MediAPI.esc(t.doctorName)} (${MediAPI.esc(t.specialization)}) &bull; Live Status: ${MediAPI.statusBadge(t.doctorStatus || 'AVAILABLE')}</div>
                            <div><strong>Scheduled:</strong> ${MediAPI.esc(t.appointmentDate)} at <strong>${MediAPI.esc(t.timeSlot)}</strong> (${MediAPI.esc(t.consultationType || 'IN_PERSON')})</div>
                            <div><strong>Payment:</strong> &#8377;${t.bookingAmount} ${MediAPI.statusBadge(t.paymentStatus)} ${t.transactionReference ? `<code>${MediAPI.esc(t.transactionReference)}</code>` : ''}</div>
                            <div style="font-size:0.74rem;color:#64748b;">Last Updated: ${MediAPI.esc(t.lastUpdatedAt || 'Live')} &bull; ${MediAPI.esc(t.disclaimer || 'Estimated wait times may adjust for clinical priority.')}</div>
                        </div>
                        <div style="text-align:right;display:grid;gap:6px;justify-items:end;">
                            <div style="font-size:0.75rem;color:#64748b;">Queue Status</div>
                            ${MediAPI.statusBadge(t.queueStatus)}
                            ${t.consultationType === 'VIDEO' && !['CANCELLED','COMPLETED','NO_SHOW'].includes(t.appointmentStatus)
                                ? `<button class="btn btn-sm btn-primary" onclick="VideoRoomModule.open(${t.appointmentId})">Join Video Room</button>` : ''}
                        </div>
                    </div>
                `;
            } catch (err) {
                area.innerHTML = MediAPI.emptyState('Unable to load token tracker', err.message);
            }
        };

        document.getElementById('trackerApptSelect').onchange = (e) => {
            this.trackedAppointmentId = parseInt(e.target.value, 10);
            loadTracker();
        };
        document.getElementById('trackerRefreshBtn').onclick = loadTracker;
        loadTracker();
        this.trackerInterval = setInterval(loadTracker, 10000);
    },

    /* 7 & 8. My Appointments (Upcoming + Cancelled + Active Credit Banner) */
    renderAppointments(appts, credits, user) {
        const body = document.getElementById('dsBody');
        const availCredits = (credits || []).filter(c => c.creditStatus === 'AVAILABLE');
        const upcoming = appts.filter(a => a.status !== 'CANCELLED');
        const cancelled = appts.filter(a => a.status === 'CANCELLED');

        body.innerHTML = `
            ${user.role === 'PATIENT' && availCredits.length > 0 ? `
                <div class="card" style="background:linear-gradient(135deg,#ecfdf5,#f0f9ff);border:1.5px solid #34d399;">
                    <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:14px;">
                        <div>
                            <div style="font-size:0.78rem;font-weight:700;color:#059669;text-transform:uppercase;">Active Same-Day Rebooking Credit Available</div>
                            <h3 style="margin:2px 0;color:#0f172a;">&#8377;200 Rebooking Credit (${MediAPI.esc(availCredits[0].creditCode)})</h3>
                            <div style="font-size:0.83rem;color:#334155;">From cancelled ${MediAPI.esc(availCredits[0].originalAppointmentCode)} (${MediAPI.esc(availCredits[0].origTokenCode)}) &bull; Valid Until: <strong>${MediAPI.esc(availCredits[0].validUntilDisplay)}</strong></div>
                        </div>
                        <button class="btn btn-primary" onclick="DocSlotModule.startOtpRebooking(${availCredits[0].creditId})">Rebook Same-Day with Mobile OTP (&rarr; &#8377;0)</button>
                    </div>
                </div>
            ` : ''}

            <div class="card">
                <div class="card-header">
                    <div>
                        <div class="card-title">${user.role === 'DOCTOR' ? 'All Appointments' : 'Upcoming & Completed Appointments'} (${upcoming.length})</div>
                        <div class="card-subtitle">Cancel &ge; 1 hour before appointment for a one-time same-day &#8377;200 Rebooking Credit (valid until 11:59:59 PM IST)</div>
                    </div>
                </div>
                ${upcoming.length === 0 ? MediAPI.emptyState('No upcoming appointments', 'Find a doctor to book your next consultation.') : `
                    <div class="table-wrap"><table class="data-table">
                        <thead><tr><th>ID / Token</th><th>${user.role === 'DOCTOR' ? 'Patient' : 'Doctor'}</th><th>Date &amp; Mode</th><th>Payment</th><th>Status</th><th>Actions</th></tr></thead>
                        <tbody>
                            ${upcoming.map(a => `
                                <tr>
                                    <td><strong>${MediAPI.esc(a.appointmentCode)}</strong><br><span class="badge badge-blue">${MediAPI.esc(a.tokenCode)}</span></td>
                                    <td><strong>${MediAPI.esc(user.role === 'DOCTOR' ? a.patientName : a.doctorName)}</strong> ${user.role !== 'DOCTOR' ? MediAPI.statusBadge(a.doctorLiveStatus || 'AVAILABLE') : ''}<br><span style="font-size:0.76rem;color:#64748b;">${MediAPI.esc(user.role === 'DOCTOR' ? a.reason : a.specialization)}</span></td>
                                    <td>${MediAPI.esc(a.appointmentDate)} <strong>${MediAPI.esc(a.timeSlot)}</strong><br>${MediAPI.statusBadge(a.consultationType || 'IN_PERSON')} ${MediAPI.statusBadge(a.priority || 'NORMAL')}</td>
                                    <td>&#8377;${a.bookingAmount}<br>${MediAPI.statusBadge(a.paymentStatus)}${a.compensationStatus === 'ISSUED' ? `<div style="margin-top:2px;"><span class="badge badge-teal">Delay Credit +&#8377;${a.compensationAmount}</span></div>` : ''}</td>
                                    <td>${MediAPI.statusBadge(a.status)}</td>
                                    <td style="white-space:nowrap;">
                                        ${user.role === 'PATIENT' ? `<button class="btn btn-sm btn-outline" onclick="DocSlotModule.trackedAppointmentId=${a.appointmentId};DocSlotModule.switchTab('tracker')">Predictor</button>` : ''}
                                        ${user.role === 'PATIENT' && !['CANCELLED','COMPLETED','NO_SHOW'].includes(a.status) && a.consultationType !== 'VIDEO'
                                            ? `<button class="btn btn-sm btn-outline" onclick="DocSlotModule.openQrModal(${a.appointmentId})">${a.qrUsed ? 'Checked In' : 'QR Code'}</button>` : ''}
                                        ${user.role === 'PATIENT' && a.consultationType === 'VIDEO' && !['CANCELLED','COMPLETED','NO_SHOW'].includes(a.status)
                                            ? `<button class="btn btn-sm btn-primary" onclick="VideoRoomModule.open(${a.appointmentId})">Join Video</button>` : ''}
                                        ${user.role === 'PATIENT' && !['CANCELLED','COMPLETED','NO_SHOW','IN_CONSULTATION'].includes(a.status)
                                            ? `<button class="btn btn-sm btn-danger" onclick="DocSlotModule.openCancelModal(${a.appointmentId})">Cancel</button>` : ''}
                                    </td>
                                </tr>
                            `).join('')}
                        </tbody>
                    </table></div>
                `}
            </div>

            ${user.role === 'PATIENT' ? `
                <div class="card">
                    <div class="card-header">
                        <div>
                            <div class="card-title">Cancelled Appointments &amp; Preserved Tokens (${cancelled.length})</div>
                            <div class="card-subtitle">Cancelled tokens are never reused and remain archived in history</div>
                        </div>
                    </div>
                    ${cancelled.length === 0 ? MediAPI.emptyState('No cancelled appointments', 'Cancelled bookings and preserved tokens appear here.') : `
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>Appointment ID</th><th>Preserved Token</th><th>Doctor</th><th>Date &amp; Slot</th><th>Status</th></tr></thead>
                            <tbody>
                                ${cancelled.map(a => `
                                    <tr>
                                        <td><strong>${MediAPI.esc(a.appointmentCode)}</strong></td>
                                        <td><span class="badge badge-gray">${MediAPI.esc(a.tokenCode)} (Preserved)</span></td>
                                        <td><strong>${MediAPI.esc(a.doctorName)}</strong> (${MediAPI.esc(a.specialization)})</td>
                                        <td>${MediAPI.esc(a.appointmentDate)} at ${MediAPI.esc(a.timeSlot)}</td>
                                        <td>${MediAPI.statusBadge(a.status)}</td>
                                    </tr>
                                `).join('')}
                            </tbody>
                        </table></div>
                    `}
                </div>
            ` : ''}
        `;
    },

    /* Feature 2: Cryptographic QR Smart Check-in Display Modal */
    async openQrModal(appointmentId) {
        MediAPI.showModal(MediAPI.loading('Generating cryptographic QR check-in code...'));
        try {
            const res = await MediAPI.get(`api/docslot/appointments/${appointmentId}/qr`);
            const q = res.data;
            MediAPI.showModal(`
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                    <div>
                        <h3>QR Smart Check-In Pass</h3>
                        <div style="font-size:0.8rem;color:#64748b;">${MediAPI.esc(q.appointmentCode)} &bull; ${MediAPI.esc(q.tokenCode)}</div>
                    </div>
                    <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
                </div>
                <div class="qr-box-card">
                    ${q.isUsed
                        ? `<div class="pay-state-box state-SUCCESS"><strong>Already Checked In</strong> (${MediAPI.esc(q.checkinMethod || 'QR_SCAN')}) at ${MediAPI.esc(q.usedAt || '')}</div>`
                        : `${window.MediQR ? MediQR.toSvg(q.qrPayload, 196) : ''}
                           <div style="font-size:0.74rem;color:#475569;">Cryptographic single-use token (zero patient PII embedded). Present to Receptionist:</div>
                           <div><code style="font-size:0.75rem;word-break:break-all;">${MediAPI.esc(q.qrPayload)}</code></div>
                           <div><button type="button" class="btn btn-sm btn-outline" id="copyQrPayloadBtn">Copy QR Token for Front Desk Scanner</button></div>`}
                    <div style="text-align:left;padding:12px;border-radius:12px;background:#fff;border:1px solid #e2e8f0;font-size:0.82rem;display:grid;gap:4px;">
                        <div><strong>Doctor:</strong> ${MediAPI.esc(q.doctorName)} (${MediAPI.esc(q.specialization)})</div>
                        <div><strong>Schedule:</strong> ${MediAPI.esc(q.appointmentDate)} at ${MediAPI.esc(q.timeSlot)} &bull; ${MediAPI.esc(q.hospitalWing || '')}</div>
                        <div><strong>Expires:</strong> ${MediAPI.esc(q.expiresAt)} &bull; <strong>Status:</strong> ${MediAPI.statusBadge(q.status)}</div>
                    </div>
                </div>
            `);
            const cBtn = document.getElementById('copyQrPayloadBtn');
            if (cBtn && q.qrPayload) {
                cBtn.onclick = async () => {
                    try { await navigator.clipboard.writeText(q.qrPayload); MediAPI.toast('QR token copied to clipboard.', 'success'); }
                    catch (_) { MediAPI.toast('Copy token: ' + q.qrPayload, 'info'); }
                };
            }
        } catch (err) {
            MediAPI.closeModal();
            MediAPI.toast(err.message, 'error');
        }
    },

    /* Feature 4 & 5G: Delay Compensation History & Digital Prescriptions */
    renderBenefitsAndRx(compensations, prescriptions) {
        const body = document.getElementById('dsBody');
        body.innerHTML = `
            <div class="card">
                <div class="card-header">
                    <div>
                        <div class="card-title">Smart Queue Delay Compensation Benefits</div>
                        <div class="card-subtitle">Automated service credits when verified post-check-in wait exceeds Admin threshold (separate from &#8377;200 Rebooking Credit)</div>
                    </div>
                </div>
                ${compensations.length === 0 ? MediAPI.emptyState('No delay compensations evaluated yet', 'Eligible delays automatically appear here when your consultation begins.') : `
                    <div class="table-wrap"><table class="data-table">
                        <thead><tr><th>Code</th><th>Appointment</th><th>Doctor</th><th>Verified Delay</th><th>Benefit</th><th>Status &amp; Policy Evaluation</th></tr></thead>
                        <tbody>
                            ${compensations.map(c => `
                                <tr>
                                    <td><code>${MediAPI.esc(c.compensationCode)}</code></td>
                                    <td><strong>${MediAPI.esc(c.appointmentCode)}</strong> (${MediAPI.esc(c.tokenCode)})</td>
                                    <td>${MediAPI.esc(c.doctorName)}</td>
                                    <td><strong>${c.verifiedDelayMinutes}m</strong> (Min: ${c.thresholdMinutes}m)</td>
                                    <td><strong>&#8377;${c.benefitAmount}</strong><br><span style="font-size:0.72rem;color:#64748b;">${MediAPI.esc(c.benefitType)}</span></td>
                                    <td>${MediAPI.statusBadge(c.status)}<div style="font-size:0.74rem;color:#475569;margin-top:2px;">${MediAPI.esc(c.decisionReason)}</div></td>
                                </tr>
                            `).join('')}
                        </tbody>
                    </table></div>
                `}
            </div>

            <div class="card">
                <div class="card-header">
                    <div>
                        <div class="card-title">Digital Prescriptions (Synced with HealthCard)</div>
                        <div class="card-subtitle">Download prescriptions issued during clinic or video consultations</div>
                    </div>
                    <button class="btn btn-sm btn-outline" onclick="AppShell.navigate('healthcard')">Open HealthCard Vault &rarr;</button>
                </div>
                <div style="padding:10px 14px;border-radius:10px;background:#fffbeb;border:1px solid #fde68a;color:#92400e;font-size:0.79rem;margin-bottom:12px;">
                    <strong>Medical Record Safety:</strong> Original doctor-approved clinical text and prescriptions are preserved verbatim and never automatically altered.
                </div>
                ${prescriptions.length === 0 ? MediAPI.emptyState('No digital prescriptions yet', 'Doctor prescriptions from completed visits appear here and in HealthCard.') : `
                    <div class="table-wrap"><table class="data-table">
                        <thead><tr><th>Rx Code</th><th>Appointment</th><th>Doctor</th><th>Medications</th><th>Date</th><th>HealthCard File</th></tr></thead>
                        <tbody>
                            ${prescriptions.map(rx => `
                                <tr>
                                    <td><code>${MediAPI.esc(rx.prescriptionCode)}</code></td>
                                    <td><strong>${MediAPI.esc(rx.appointmentCode)}</strong> (${MediAPI.esc(rx.tokenCode)})</td>
                                    <td>${MediAPI.esc(rx.doctorName)}</td>
                                    <td style="font-size:0.8rem;"><strong>${MediAPI.esc(rx.diagnosisNotes || '')}</strong><br>${MediAPI.esc(rx.medicationsSummary)}</td>
                                    <td style="font-size:0.78rem;">${MediAPI.esc(rx.appointmentDate)}</td>
                                    <td>${rx.downloadUrl ? `<a class="btn btn-sm btn-outline" href="${MediAPI.esc(rx.downloadUrl)}" target="_blank">Download Rx</a>` : '—'}</td>
                                </tr>
                            `).join('')}
                        </tbody>
                    </table></div>
                `}
            </div>
        `;
    },

    /* Module 4: Cancellation Confirmation & Same-Day Credit Notice */
    async openCancelModal(appointmentId) {
        try {
            const res = await MediAPI.get(`api/docslot/appointments/${appointmentId}/cancel-preview`);
            const p = res.data;
            MediAPI.showModal(`
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                    <h3>Are you sure you want to cancel this appointment?</h3>
                    <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
                </div>
                <div style="padding:14px;border-radius:14px;background:#f8fafc;border:1px solid #e2e8f0;font-size:0.86rem;display:grid;gap:6px;margin-bottom:14px;">
                    <div><strong>Appointment ID:</strong> ${MediAPI.esc(p.appointmentCode)} &bull; <strong>Token:</strong> ${MediAPI.esc(p.tokenCode)}</div>
                    <div><strong>Doctor:</strong> ${MediAPI.esc(p.doctorName)} (${MediAPI.esc(p.specialization)})</div>
                    <div><strong>Date &amp; Time:</strong> ${MediAPI.esc(p.appointmentDate)} at <strong>${MediAPI.esc(p.timeSlot)}</strong></div>
                    <div><strong>1-Hour Cancellation Deadline:</strong> ${MediAPI.esc(p.cancellationDeadline)}</div>
                </div>
                ${p.willIssueCredit ? `
                    <div style="padding:12px 14px;border-radius:12px;background:#ecfdf5;border:1px solid #a7f3d0;color:#065f46;font-size:0.84rem;margin-bottom:16px;">
                        <strong>Eligible for Same-Day Rebooking Credit:</strong> Cancelling now converts your &#8377;200 booking fee into a one-time <strong>&#8377;200 Rebooking Credit</strong> (not a cash refund), valid until <strong>${MediAPI.esc(p.creditValidUntilLabel)}</strong>.
                    </div>
                ` : `
                    <div style="padding:12px 14px;border-radius:12px;background:#fff1f2;border:1px solid #fecdd3;color:#be123c;font-size:0.84rem;margin-bottom:16px;">
                        <strong>Warning &ndash; No Free Rebooking Credit:</strong> ${!p.eligibleForCredit ? 'This cancellation is less than 1 hour before the scheduled appointment.' : 'This appointment was already rebooked using a credit.'}
                    </div>
                `}
                <div style="display:flex;justify-content:flex-end;gap:10px;">
                    <button class="btn btn-outline" onclick="MediAPI.closeModal()">Keep Appointment</button>
                    <button class="btn btn-danger" id="confirmCancelApptBtn">Confirm Cancellation</button>
                </div>
            `);
            document.getElementById('confirmCancelApptBtn').onclick = async () => {
                try {
                    const cRes = await MediAPI.post(`api/docslot/appointments/${appointmentId}/cancel`, {});
                    AppShell.refreshNotifications();
                    this.openCancelConfirmationModal(cRes.data);
                } catch (err) {
                    MediAPI.toast(err.message, 'error');
                }
            };
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    openCancelConfirmationModal(d) {
        MediAPI.showModal(`
            <div style="text-align:center;padding:8px 0;">
                <div style="width:58px;height:58px;border-radius:50%;background:${d.creditIssued ? '#dcfce7' : '#fee2e2'};color:${d.creditIssued ? '#15803d' : '#be123c'};display:grid;place-items:center;margin:0 auto 12px;">
                    <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4"><path d="M9 12l2 2 4-4"/><circle cx="12" cy="12" r="9"/></svg>
                </div>
                <h2 style="margin-bottom:4px;">Cancellation Confirmed</h2>
                <p style="font-size:0.84rem;color:#64748b;margin-bottom:14px;">Original token preserved in appointment history and slot released safely.</p>
                <div style="text-align:left;padding:14px;border-radius:14px;background:#f8fafc;border:1px solid #e2e8f0;display:grid;gap:7px;font-size:0.86rem;margin-bottom:16px;">
                    <div style="display:flex;justify-content:space-between;"><span>Appointment ID:</span><strong>${MediAPI.esc(d.appointmentCode)}</strong></div>
                    <div style="display:flex;justify-content:space-between;"><span>Original Token:</span><strong>${MediAPI.esc(d.originalTokenCode)} (Preserved)</strong></div>
                    <div style="display:flex;justify-content:space-between;"><span>Status:</span>${MediAPI.statusBadge('CANCELLED')}</div>
                    <div style="display:flex;justify-content:space-between;"><span>Rebooking Credit:</span><strong style="color:${d.creditIssued ? '#059669' : '#be123c'};">${d.creditIssued ? '₹200 (' + MediAPI.esc(d.creditCode) + ')' : '₹0 (Not Eligible)'}</strong></div>
                    ${d.creditIssued ? `
                        <div style="display:flex;justify-content:space-between;"><span>Usage:</span><strong>One time</strong></div>
                        <div style="display:flex;justify-content:space-between;"><span>Valid Until:</span><strong>${MediAPI.esc(d.validUntilDisplay)}</strong></div>
                    ` : ''}
                </div>
                <div style="display:flex;justify-content:center;gap:10px;flex-wrap:wrap;">
                    <button class="btn btn-outline" onclick="MediAPI.closeModal();DocSlotModule.switchTab('appointments');">Back to My Appointments</button>
                    ${d.creditIssued ? `<button class="btn btn-primary" onclick="DocSlotModule.startOtpRebooking(${d.creditId})">Rebook Same-Day via OTP &rarr;</button>` : ''}
                </div>
            </div>
        `);
    },

    /* Module 5 & 8: Credits (Active / Used / Expired) + Rebooking History + OTP Same-Day Rebooking */
    renderMyCredits(credits) {
        const body = document.getElementById('dsBody');
        const active = credits.filter(c => c.creditStatus === 'AVAILABLE');
        const used = credits.filter(c => c.creditStatus === 'USED');
        const expired = credits.filter(c => c.creditStatus === 'EXPIRED');

        const renderCard = (c) => `
            <div class="lux-card" style="border:1.5px solid ${c.creditStatus === 'AVAILABLE' ? '#34d399' : '#e2e8f0'};background:${c.creditStatus === 'AVAILABLE' ? '#f0fdf9' : '#fff'};">
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;">
                    <div>
                        <span style="font-size:1.25rem;font-weight:800;color:#0f172a;">&#8377;${c.creditAmount} Credit</span>
                        <div style="font-size:0.75rem;color:#64748b;"><code>${MediAPI.esc(c.creditCode)}</code> &bull; One-Time Use</div>
                    </div>
                    ${MediAPI.statusBadge(c.creditStatus)}
                </div>
                <div style="font-size:0.83rem;color:#334155;display:grid;gap:4px;margin-bottom:12px;">
                    <div><strong>Cancelled Appt:</strong> ${MediAPI.esc(c.originalAppointmentCode)} (${MediAPI.esc(c.origTokenCode)}) on ${MediAPI.esc(c.origDate)} ${MediAPI.esc(c.origTime)}</div>
                    <div><strong>Original Doctor:</strong> ${MediAPI.esc(c.doctorName)} (${MediAPI.esc(c.specialization)})</div>
                    <div><strong>Valid Until:</strong> <strong>${MediAPI.esc(c.validUntilDisplay)}</strong></div>
                    ${c.creditStatus === 'AVAILABLE' ? `<div><strong>Remaining Today:</strong> <span class="countdown-text" data-expiry="${MediAPI.esc(c.expiresAt)}" style="color:#059669;font-weight:700;">Calculating...</span></div>` : ''}
                    ${c.usedForAppointmentId ? `<div><strong>Rebooked To:</strong> ${MediAPI.esc(c.usedForAppointmentCode)} (${MediAPI.esc(c.usedTokenCode)}) with ${MediAPI.esc(c.usedDoctorName || '')} at ${MediAPI.esc(c.usedTime || '')}</div>` : ''}
                </div>
                ${c.creditStatus === 'AVAILABLE' ? `<button class="btn btn-primary" onclick="DocSlotModule.startOtpRebooking(${c.creditId})">Book Again &ndash; Verify Mobile OTP (&#8377;0)</button>` : ''}
            </div>
        `;

        body.innerHTML = `
            <div class="card">
                <div class="card-header">
                    <div>
                        <div class="card-title">Active Rebooking Credits (${active.length})</div>
                        <div class="card-subtitle">Same-day one-time &#8377;200 credit expiring 11:59:59 PM IST on cancellation date</div>
                    </div>
                </div>
                ${active.length === 0 ? MediAPI.emptyState('No active credits right now', 'Eligible cancellations (1+ hour prior) generate a ₹200 same-day credit.') : `<div class="grid-2">${active.map(renderCard).join('')}</div>`}
            </div>

            <div class="grid-2">
                <div class="card">
                    <div class="card-header"><div class="card-title">Used Credits &amp; Rebooking History (${used.length})</div></div>
                    ${used.length === 0 ? MediAPI.emptyState('No redeemed credits yet', 'Redeemed same-day rebookings appear here.') : `<div style="display:grid;gap:12px;">${used.map(renderCard).join('')}</div>`}
                </div>
                <div class="card">
                    <div class="card-header"><div class="card-title">Expired Credits (${expired.length})</div></div>
                    ${expired.length === 0 ? MediAPI.emptyState('No expired credits', 'Unused credits expire at 11:59:59 PM IST on cancellation day.') : `<div style="display:grid;gap:12px;">${expired.map(renderCard).join('')}</div>`}
                </div>
            </div>
        `;
        this.startCountdowns();
    },

    /* Module 5 Step-by-Step Same-Day OTP Rebooking Wizard */
    startOtpRebooking(creditId) {
        let step = 1; // 1: Send OTP, 2: Verify OTP, 3: Pick Same-Day Slot, 4: Summary & Confirm
        let maskedPhone = '';
        let providerMode = '';
        let rebookData = null;
        let chosenSlot = null;

        const renderStep = () => {
            MediAPI.showModal(`
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                    <div>
                        <h3>Same-Day Rebooking &ndash; Free Credit (&#8377;200)</h3>
                        <div style="font-size:0.8rem;color:#059669;">OTP-verified one-time same-day slot redemption</div>
                    </div>
                    <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
                </div>

                <div class="otp-steps-bar">
                    <div class="otp-step-pill ${step === 1 ? 'active' : 'done'}">1. Mobile Number</div>
                    <div class="otp-step-pill ${step === 2 ? 'active' : (step > 2 ? 'done' : '')}">2. Verify OTP</div>
                    <div class="otp-step-pill ${step === 3 ? 'active' : (step > 3 ? 'done' : '')}">3. Same-Day Slot</div>
                    <div class="otp-step-pill ${step === 4 ? 'active' : ''}">4. Confirm (&#8377;0)</div>
                </div>

                ${step === 1 ? `
                    <form id="otpSendForm" style="display:grid;gap:12px;">
                        <p style="font-size:0.85rem;color:#475569;">Enter your registered MediCare mobile number to receive a 6-digit verification OTP.</p>
                        <div>
                            <label class="field-label">Registered Mobile Number *</label>
                            <input type="text" id="otpPhoneInput" class="input" placeholder="e.g., +91-9876543210" value="${MediAPI.esc(AppShell.currentUser.phone || '')}" required>
                        </div>
                        <div style="display:flex;justify-content:flex-end;gap:10px;">
                            <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                            <button type="submit" class="btn btn-primary">Send Verification OTP &rarr;</button>
                        </div>
                    </form>
                ` : ''}

                ${step === 2 ? `
                    <form id="otpVerifyForm" style="display:grid;gap:12px;">
                        <div style="padding:10px 12px;border-radius:10px;background:#f0f9ff;border:1px solid #bae6fd;font-size:0.82rem;color:#0369a1;">
                            OTP dispatched to <strong>${MediAPI.esc(maskedPhone)}</strong> via <strong>${MediAPI.esc(providerMode)}</strong> (valid 5 mins, max 3 attempts).
                        </div>
                        <div>
                            <label class="field-label">Enter 6-Digit OTP *</label>
                            <input type="text" id="otpCodeInput" class="input" maxlength="6" pattern="\\d{6}" placeholder="Enter 6-digit OTP" required>
                        </div>
                        <div style="display:flex;justify-content:space-between;gap:10px;">
                            <button type="button" class="btn btn-sm btn-outline" onclick="DocSlotModule.startOtpRebooking(${creditId})">Resend / Change Number</button>
                            <button type="submit" class="btn btn-primary">Verify OTP &amp; Load Same-Day Slots &rarr;</button>
                        </div>
                    </form>
                ` : ''}

                ${step === 3 && rebookData ? `
                    <div style="font-size:0.83rem;color:#334155;margin-bottom:10px;">
                        Available doctors &amp; slots for <strong>${MediAPI.esc(rebookData.sameDayDate)}</strong> (expires ${MediAPI.esc(rebookData.validUntilDisplay)}):
                    </div>
                    <div style="display:grid;gap:12px;max-height:52vh;overflow-y:auto;">
                        ${[...(rebookData.sameDoctorOptions || []), ...(rebookData.otherDoctorOptions || [])].length === 0
                            ? MediAPI.emptyState('No remaining open slots today', 'No doctors have open slots left on this cancellation date.')
                            : [...(rebookData.sameDoctorOptions || []), ...(rebookData.otherDoctorOptions || [])].map(group => `
                                <div style="padding:12px;border:1px solid ${group.doctorId === rebookData.originalDoctorId ? '#34d399' : '#e2e8f0'};border-radius:12px;">
                                    <div style="font-weight:700;margin-bottom:6px;">
                                        ${MediAPI.esc(group.doctorName)} &bull; <span style="color:#0284c7;">${MediAPI.esc(group.specialization)}</span>
                                        ${group.doctorId === rebookData.originalDoctorId ? '<span class="badge badge-green">Original Doctor</span>' : ''}
                                    </div>
                                    <div class="slot-grid">
                                        ${group.slots.map(s => `
                                            <button type="button" class="slot-btn" data-rdoc="${group.doctorId}" data-rname="${MediAPI.esc(group.doctorName)}" data-rspec="${MediAPI.esc(group.specialization)}" data-rdate="${MediAPI.esc(group.date)}" data-rtime="${MediAPI.esc(s.time)}">
                                                ${MediAPI.esc(s.time)}
                                            </button>
                                        `).join('')}
                                    </div>
                                </div>
                            `).join('')}
                    </div>
                ` : ''}

                ${step === 4 && chosenSlot ? `
                    <div style="font-size:0.86rem;color:#334155;">
                        <div><strong>Selected Doctor:</strong> ${MediAPI.esc(chosenSlot.doctorName)} (${MediAPI.esc(chosenSlot.specialization)})</div>
                        <div><strong>Same-Day Schedule:</strong> ${MediAPI.esc(chosenSlot.date)} at <strong>${MediAPI.esc(chosenSlot.time)}</strong></div>
                    </div>
                    <div class="rebook-summary-box">
                        <div style="display:flex;justify-content:space-between;"><span>Original Payment:</span><strong>&#8377;200</strong></div>
                        <div style="display:flex;justify-content:space-between;"><span>Available Rebooking Credit:</span><strong>&#8377;200</strong></div>
                        <div style="display:flex;justify-content:space-between;color:#059669;"><span>Credit Applied (${MediAPI.esc(rebookData.creditCode)}):</span><strong>- &#8377;200</strong></div>
                        <div style="display:flex;justify-content:space-between;"><span>Additional Amount:</span><strong>&#8377;0</strong></div>
                        <div style="display:flex;justify-content:space-between;border-top:1px dashed #2dd4bf;padding-top:6px;font-size:1.05rem;color:#0f766e;">
                            <strong>Final Amount Payable:</strong><strong>&#8377;0</strong>
                        </div>
                    </div>
                    <div style="display:flex;justify-content:space-between;gap:10px;">
                        <button type="button" class="btn btn-outline" id="backToSlotsBtn">&larr; Choose Different Slot</button>
                        <button type="button" class="btn btn-primary" id="confirmZeroRebookBtn">Confirm Free Rebooking (&#8377;0)</button>
                    </div>
                ` : ''}
            `);

            if (step === 1) {
                document.getElementById('otpSendForm').onsubmit = async (e) => {
                    e.preventDefault();
                    const phoneNumber = document.getElementById('otpPhoneInput').value.trim();
                    try {
                        const res = await MediAPI.post('api/docslot/otp/send', { creditId, phoneNumber });
                        maskedPhone = res.data.maskedPhone;
                        providerMode = res.data.providerMode;
                        MediAPI.toast('Verification OTP sent to ' + maskedPhone, 'success');
                        step = 2;
                        renderStep();
                    } catch (err) {
                        MediAPI.toast(err.message, 'error');
                    }
                };
            } else if (step === 2) {
                document.getElementById('otpVerifyForm').onsubmit = async (e) => {
                    e.preventDefault();
                    const otp = document.getElementById('otpCodeInput').value.trim();
                    try {
                        await MediAPI.post('api/docslot/otp/verify', { creditId, otp });
                        const optRes = await MediAPI.get(`api/docslot/credits/${creditId}/options`);
                        rebookData = optRes.data;
                        step = 3;
                        renderStep();
                    } catch (err) {
                        MediAPI.toast(err.message, 'error');
                    }
                };
            } else if (step === 3) {
                document.querySelectorAll('.slot-btn[data-rdoc]').forEach(btn => {
                    btn.onclick = () => {
                        chosenSlot = {
                            doctorId: parseInt(btn.dataset.rdoc, 10),
                            doctorName: btn.dataset.rname,
                            specialization: btn.dataset.rspec,
                            date: btn.dataset.rdate,
                            time: btn.dataset.rtime
                        };
                        step = 4;
                        renderStep();
                    };
                });
            } else if (step === 4) {
                document.getElementById('backToSlotsBtn').onclick = () => { step = 3; renderStep(); };
                document.getElementById('confirmZeroRebookBtn').onclick = async () => {
                    const btn = document.getElementById('confirmZeroRebookBtn');
                    btn.disabled = true;
                    btn.textContent = 'Confirming Free Rebooking...';
                    try {
                        const holdRes = await MediAPI.post('api/docslot/hold', {
                            doctorId: chosenSlot.doctorId,
                            appointmentDate: chosenSlot.date,
                            timeSlot: chosenSlot.time
                        });
                        const confRes = await MediAPI.post('api/docslot/confirm-booking', {
                            slotId: holdRes.data.slotId,
                            doctorId: chosenSlot.doctorId,
                            appointmentDate: chosenSlot.date,
                            timeSlot: chosenSlot.time,
                            priority: 'NORMAL',
                            reason: 'Same-day rebooking using ₹200 credit ' + rebookData.creditCode,
                            paymentMode: 'CREDIT',
                            creditId
                        });
                        AppShell.refreshNotifications();
                        this.openConfirmationModal(confRes.data);
                    } catch (err) {
                        MediAPI.toast(err.message, 'error');
                        step = 3;
                        renderStep();
                    }
                };
            }
        };

        renderStep();
    },

    /* 10. Waiting List & Smart Slot Recovery Offers */
    renderWaitingList(waitlist, doctors) {
        const body = document.getElementById('dsBody');
        const today = this.todayIstStr();
        body.innerHTML = `
            <div class="grid-2">
                <div class="card">
                    <div class="card-header"><div class="card-title">Join Slot Recovery Waiting List</div></div>
                    <form id="joinWaitlistForm" style="display:flex;flex-direction:column;gap:12px;">
                        <div>
                            <label class="field-label">Select Doctor *</label>
                            <select class="input" id="wlDoctorId" required>
                                ${doctors.map(d => `<option value="${d.doctorId}">${MediAPI.esc(d.fullName)} (${MediAPI.esc(d.specialization)})</option>`).join('')}
                            </select>
                        </div>
                        <div class="form-grid">
                            <div><label class="field-label">Preferred Date *</label><input type="date" class="input" id="wlDate" min="${today}" value="${today}" required></div>
                            <div><label class="field-label">Preferred Time (Optional)</label><input type="time" class="input" id="wlTime"></div>
                        </div>
                        <button type="submit" class="btn btn-primary">Join Waiting List</button>
                    </form>
                </div>

                <div class="card">
                    <div class="card-header">
                        <div><div class="card-title">My Waiting List &amp; 10-Min Recovery Offers</div><div class="card-subtitle">When a slot cancels, you get 10 minutes to accept &amp; pay &#8377;200</div></div>
                    </div>
                    ${waitlist.length === 0 ? MediAPI.emptyState('No waiting list entries', 'Join a waiting list to receive automatic slot recovery offers.') : `
                        <div style="display:flex;flex-direction:column;gap:10px;">
                            ${waitlist.map(w => `
                                <div style="padding:14px;border-radius:14px;border:1.5px solid ${w.offerStatus === 'OFFERED' ? '#8b5cf6' : '#e2e8f0'};background:${w.offerStatus === 'OFFERED' ? '#f5f3ff' : '#f8fafc'};">
                                    <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px;">
                                        <strong>${MediAPI.esc(w.doctorName)} <span style="font-weight:500;color:#64748b;">(Queue #${w.queuePosition})</span></strong>
                                        ${MediAPI.statusBadge(w.offerStatus)}
                                    </div>
                                    <div style="font-size:0.82rem;color:#475569;">Date: ${MediAPI.esc(w.preferredDate)} &bull; Preferred: ${MediAPI.esc(w.preferredTime || 'ANY')}</div>
                                    ${w.offerStatus === 'OFFERED' ? `
                                        <div style="margin-top:8px;padding:10px;border-radius:10px;background:#fff;border:1px solid #ddd6fe;">
                                            <div style="font-size:0.84rem;font-weight:700;color:#6d28d9;margin-bottom:6px;">
                                                Slot Offered: ${MediAPI.esc(w.offeredTimeSlot)} &bull; Expires in: <span class="countdown-text" data-expiry="${MediAPI.esc(w.offerExpiryTime)}">10:00</span>
                                            </div>
                                            <div style="display:flex;gap:8px;">
                                                <button class="btn btn-sm btn-primary" onclick="DocSlotModule.acceptWaitOffer(${w.waitingId})">Accept &amp; Pay &#8377;200</button>
                                                <button class="btn btn-sm btn-outline" onclick="DocSlotModule.declineWaitOffer(${w.waitingId})">Decline</button>
                                            </div>
                                        </div>
                                    ` : (w.offerStatus === 'WAITING' ? `<div style="margin-top:8px;"><button class="btn btn-sm btn-outline" onclick="DocSlotModule.declineWaitOffer(${w.waitingId})">Leave Waiting List</button></div>` : '')}
                                </div>
                            `).join('')}
                        </div>
                    `}
                </div>
            </div>
        `;
        document.getElementById('joinWaitlistForm').onsubmit = async (e) => {
            e.preventDefault();
            try {
                const res = await MediAPI.post('api/docslot/waitlist', {
                    doctorId: parseInt(document.getElementById('wlDoctorId').value, 10),
                    preferredDate: document.getElementById('wlDate').value,
                    preferredTime: document.getElementById('wlTime').value || 'ANY'
                });
                MediAPI.toast(`Joined waiting list at position #${res.data.queuePosition}.`, 'success');
                this.render(document.getElementById('pageContent'), AppShell.currentUser);
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };
        this.startCountdowns();
    },

    async acceptWaitOffer(waitingId) {
        try {
            const res = await MediAPI.post(`api/docslot/waitlist/${waitingId}/accept`, {});
            this.openPaymentModal({
                ...res.data,
                priority: 'NORMAL',
                reason: 'Recovered slot accepted from waiting list'
            });
        } catch (err) {
            MediAPI.toast(err.message, 'error');
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        }
    },

    async declineWaitOffer(waitingId) {
        try {
            await MediAPI.post(`api/docslot/waitlist/${waitingId}/decline`, {});
            MediAPI.toast('Updated waiting list; slot forwarded to next eligible patient.', 'info');
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    /* Module 6 & 8: Payments Ledger (All States) + Immutable Token Audit History */
    renderPayments(payments, tokenHistory) {
        const body = document.getElementById('dsBody');
        body.innerHTML = `
            <div class="card">
                <div class="card-header"><div class="card-title">Payment History (All States: Success / Failed / Cancelled / Pending)</div></div>
                ${payments.length === 0 ? MediAPI.emptyState('No payments recorded yet', 'All UPI gateway transactions appear here.') : `
                    <div class="table-wrap"><table class="data-table">
                        <thead><tr><th>Order / Txn Ref</th><th>Appointment &amp; Token</th><th>Doctor</th><th>Amount</th><th>Method</th><th>Status</th><th>Timestamp</th></tr></thead>
                        <tbody>
                            ${payments.map(p => `
                                <tr>
                                    <td><code>${MediAPI.esc(p.paymentOrderRef)}</code>${p.transactionReference ? `<br><span style="font-size:0.74rem;color:#059669;">${MediAPI.esc(p.transactionReference)}</span>` : ''}</td>
                                    <td>${p.appointmentId ? `<strong>${MediAPI.esc(p.appointmentCode)}</strong> (${MediAPI.esc(p.tokenCode)})<br><span style="font-size:0.76rem;color:#64748b;">${MediAPI.esc(p.appointmentDate)} ${MediAPI.esc(p.timeSlot)}</span>` : `<span style="font-size:0.78rem;color:#64748b;">${MediAPI.esc(p.failureReason || 'Not bound to booking')}</span>`}</td>
                                    <td>${p.doctorName ? `<strong>${MediAPI.esc(p.doctorName)}</strong>` : '—'}</td>
                                    <td><strong>&#8377;${p.amount}</strong></td>
                                    <td>${MediAPI.esc(p.paymentMethod)}</td>
                                    <td>${MediAPI.statusBadge(p.paymentStatus)}</td>
                                    <td style="font-size:0.78rem;">${MediAPI.esc(p.paymentDate)}</td>
                                </tr>
                            `).join('')}
                        </tbody>
                    </table></div>
                `}
            </div>

            <div class="card">
                <div class="card-header"><div class="card-title">Token &amp; Rebooking Audit History</div><div class="card-subtitle">Preserves all historical TKN tokens across bookings, cancellations &amp; rebookings</div></div>
                ${tokenHistory.length === 0 ? MediAPI.emptyState('No token history yet', 'Confirmed and cancelled tokens are archived here.') : `
                    <div class="table-wrap"><table class="data-table">
                        <thead><tr><th>Token</th><th>Appointment ID</th><th>Doctor</th><th>Session</th><th>Status</th><th>Notes</th></tr></thead>
                        <tbody>
                            ${tokenHistory.map(h => `
                                <tr>
                                    <td><span class="badge badge-blue">${MediAPI.esc(h.tokenCode)}</span></td>
                                    <td><strong>${MediAPI.esc(h.appointmentCode)}</strong></td>
                                    <td>${MediAPI.esc(h.doctorName)}</td>
                                    <td>${MediAPI.esc(h.sessionDate)} ${MediAPI.esc(h.timeSlot)}</td>
                                    <td>${MediAPI.statusBadge(h.status)}</td>
                                    <td style="font-size:0.8rem;color:#475569;">${MediAPI.esc(h.note || '')}</td>
                                </tr>
                            `).join('')}
                        </tbody>
                    </table></div>
                `}
            </div>
        `;
    },

    /* 11. Doctor Queue & Live Availability Dashboard */
    async renderDoctorQueue(user) {
        const body = document.getElementById('dsBody');
        body.innerHTML = MediAPI.loading('Loading Doctor Queue & Live Status...');
        try {
            const res = await MediAPI.get('api/docslot/doctor-queue');
            const q = res.data;
            const doc = q.doctor || {};
            const liveSt = doc.liveStatus || 'AVAILABLE';
            const queueList = q.allAppointments || [];
            body.innerHTML = `
                <div class="card" style="background:linear-gradient(135deg,#f8fafc,#f0f9ff);border:1.5px solid #bae6fd;">
                    <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:12px;">
                        <div>
                            <div style="font-size:0.76rem;font-weight:700;color:#0369a1;text-transform:uppercase;">Live Doctor Availability Control</div>
                            <div style="display:flex;align-items:center;gap:8px;margin-top:4px;">
                                <strong style="font-size:1.05rem;">Current Status:</strong>
                                ${MediAPI.statusBadge(liveSt)}
                                ${doc.delayMinutes > 0 ? `<span class="badge badge-orange">+${doc.delayMinutes} mins delay</span>` : ''}
                            </div>
                        </div>
                        <form id="docLiveStatusForm" style="display:flex;gap:8px;flex-wrap:wrap;align-items:center;">
                            <select class="input" id="docLiveSel" style="width:155px;">
                                ${['AVAILABLE','BUSY','DELAYED','ON_BREAK','ON_LEAVE','OFFLINE'].map(s => `<option value="${s}" ${liveSt === s ? 'selected' : ''}>${s}</option>`).join('')}
                            </select>
                            <input type="number" class="input" id="docDelayInp" min="0" max="240" value="${doc.delayMinutes || 0}" placeholder="Delay mins" style="width:105px;" title="Delay in minutes">
                            <input type="text" class="input" id="docNoteInp" value="${MediAPI.esc(doc.statusNote || '')}" placeholder="Status note..." style="width:185px;">
                            <button type="submit" class="btn btn-sm btn-primary">Update Status</button>
                        </form>
                    </div>
                </div>

                <div class="kpi-grid">
                    <div class="kpi-card"><div class="kpi-label">Currently Serving Token</div><div class="kpi-value" style="color:#0d9488;">${q.currentlyServingToken ? 'TKN-' + q.currentlyServingToken : '—'}</div><div style="font-size:0.78rem;color:#64748b;">Active consultation</div></div>
                    <div class="kpi-card"><div class="kpi-label">Next Patient Token</div><div class="kpi-value" style="color:#0284c7;">${q.nextPatientToken ? 'TKN-' + q.nextPatientToken : '—'}</div><div style="font-size:0.78rem;color:#64748b;">Waiting in queue</div></div>
                    <div class="kpi-card"><div class="kpi-label">Booked / Completed</div><div class="kpi-value">${q.totalBooked} / ${q.completedCount}</div><div style="font-size:0.78rem;color:#64748b;">${q.cancelledCount} cancelled</div></div>
                    <div class="kpi-card"><div class="kpi-label">Waiting List Count</div><div class="kpi-value" style="color:#7c3aed;">${q.waitingListCount}</div><div style="font-size:0.78rem;color:#64748b;">Waiting for slot recovery</div></div>
                </div>

                <div class="card">
                    <div class="card-header">
                        <div><div class="card-title">Daily Consultation Queue (${MediAPI.esc(user.fullName)})</div><div class="card-subtitle">Manage In-Person &amp; Video consultations, admit waiting rooms, and issue HealthCard prescriptions</div></div>
                    </div>
                    ${queueList.length === 0 ? MediAPI.emptyState('Queue is empty', 'No booked appointments yet.') : `
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>Token / ID</th><th>Patient</th><th>Date &amp; Mode</th><th>Reason</th><th>Status</th><th>Queue &amp; Video Actions</th></tr></thead>
                            <tbody>
                                ${queueList.map(a => `
                                    <tr>
                                        <td><strong style="font-size:1.05rem;color:#0284c7;">${MediAPI.esc(a.tokenCode)}</strong><br><span style="font-size:0.74rem;color:#64748b;">${MediAPI.esc(a.appointmentCode)}</span></td>
                                        <td><strong>${MediAPI.esc(a.patientName)}</strong><br><span style="font-size:0.75rem;color:#64748b;">Blood: ${MediAPI.esc(a.patientBloodGroup || 'N/A')}</span></td>
                                        <td>${MediAPI.esc(a.appointmentDate)} <strong>${MediAPI.esc(a.timeSlot)}</strong><br>${MediAPI.statusBadge(a.consultationType || 'IN_PERSON')} ${MediAPI.statusBadge(a.priority || 'NORMAL')}</td>
                                        <td>${MediAPI.esc(a.reason)}</td>
                                        <td>${MediAPI.statusBadge(a.queueStatus)}</td>
                                        <td style="white-space:nowrap;">
                                            ${a.consultationType === 'VIDEO' && !['CANCELLED','COMPLETED','NO_SHOW'].includes(a.status)
                                                ? `<button class="btn btn-sm btn-primary" onclick="VideoRoomModule.open(${a.appointmentId})">Video Room</button>` : ''}
                                            ${['CONFIRMED','CHECKED_IN','WAITING','BOOKED','PENDING'].includes(a.status) && a.consultationType !== 'VIDEO' ? `
                                                <button class="btn btn-sm btn-primary" onclick="DocSlotModule.docAction(${a.appointmentId}, 'START')">Start</button>
                                                <button class="btn btn-sm btn-outline" onclick="DocSlotModule.docAction(${a.appointmentId}, 'NO_SHOW')">No Show</button>
                                            ` : ''}
                                            ${a.status === 'IN_CONSULTATION' && a.consultationType !== 'VIDEO' ? `
                                                <button class="btn btn-sm btn-success" onclick="DocSlotModule.completeConsultation(${a.appointmentId})">Complete</button>
                                            ` : ''}
                                            ${['IN_CONSULTATION','COMPLETED'].includes(a.status) ? `
                                                <button class="btn btn-sm btn-outline" onclick="DocSlotModule.openRxModal(${a.appointmentId}, '${MediAPI.esc(a.patientName)}')">Digital Rx</button>
                                            ` : ''}
                                        </td>
                                    </tr>
                                `).join('')}
                            </tbody>
                        </table></div>
                    `}
                </div>
            `;

            document.getElementById('docLiveStatusForm').onsubmit = async (e) => {
                e.preventDefault();
                try {
                    await MediAPI.put('api/docslot/doctor-status', {
                        liveStatus: document.getElementById('docLiveSel').value,
                        delayMinutes: parseInt(document.getElementById('docDelayInp').value || '0', 10),
                        statusNote: document.getElementById('docNoteInp').value.trim()
                    });
                    MediAPI.toast('Live availability status updated & wait estimates recalculated.', 'success');
                    AppShell.refreshNotifications();
                    this.renderDoctorQueue(user);
                } catch (err) {
                    MediAPI.toast(err.message, 'error');
                }
            };
        } catch (err) {
            body.innerHTML = MediAPI.emptyState('Error loading doctor queue', err.message);
        }
    },

    async renderVideoDashboard(appts, prescriptions, cfg, user) {
        const body = document.getElementById('dsBody');
        const videoAppts = (appts || []).filter(a => a.consultationType === 'VIDEO');
        const isDoc = user.role === 'DOCTOR';
        const vcfg = cfg.videoConfig || {};
        const activeVideo = videoAppts.filter(a => !['CANCELLED', 'COMPLETED', 'NO_SHOW'].includes(a.status));
        const pastVideo = videoAppts.filter(a => ['CANCELLED', 'COMPLETED', 'NO_SHOW'].includes(a.status));
        const waitingCount = activeVideo.filter(a => a.patientInWaitingRoom).length;

        body.innerHTML = `
            <div class="emergency-disclaimer">
                <span>&#9888;&#65039;</span>
                <div><strong>Emergency Notice:</strong> For urgent or life-threatening medical symptoms, contact Emergency Services (108 / nearest ER) immediately instead of waiting for a video consultation.</div>
            </div>

            <div class="card" style="display:flex;justify-content:space-between;align-items:center;gap:14px;flex-wrap:wrap;">
                <div>
                    <div class="card-title">${isDoc ? 'Doctor Video Consultation Center' : 'Patient Video Consultation Hub'}</div>
                    <div class="card-subtitle">
                        ${isDoc
                            ? `Active Video Consults: <strong>${activeVideo.length}</strong> &bull; Patients Waiting in Room: <strong style="color:#0d9488;">${waitingCount}</strong>`
                            : `Service Status: ${vcfg.videoServiceEnabled !== false ? '<strong style="color:#059669;">Online &amp; Encrypted</strong>' : '<strong style="color:#be123c;">Temporarily Disabled</strong>'} &bull; Join opens ${vcfg.joinWindowBeforeMinutes ?? 15}m before slot &bull; Consent: ${vcfg.requirePatientConsent !== false ? 'Required' : 'Optional'}`}
                    </div>
                </div>
                <div style="display:flex;gap:8px;flex-wrap:wrap;">
                    <button type="button" class="btn btn-outline" onclick="VideoRoomModule.openDeviceCheckStandalone()">Pre-Call Device Test (Cam / Mic / Speaker)</button>
                    ${!isDoc ? `<button type="button" class="btn btn-primary" onclick="DocSlotModule.filters.consultationType='VIDEO';DocSlotModule.switchTab('discover')">Book Video Consult</button>` : ''}
                </div>
            </div>

            <div class="card">
                <div class="card-header">
                    <div><div class="card-title">${isDoc ? "Today's & Upcoming Video Consultations" : 'Upcoming & Active Video Consultations'}</div><div class="card-subtitle">Authenticated end-to-end WebRTC sessions with HealthCard prescription sync (no automatic recording)</div></div>
                </div>
                ${activeVideo.length === 0 ? MediAPI.emptyState('No active video consultations', isDoc ? 'Patients who book Video Consultation slots appear here.' : 'Book a doctor who supports Video Consultation to start.') : `
                    <div class="table-wrap"><table class="data-table">
                        <thead><tr><th>ID &amp; Token</th><th>${isDoc ? 'Patient' : 'Doctor &amp; Specialty'}</th><th>Schedule</th><th>Room &amp; Consent State</th><th>Actions</th></tr></thead>
                        <tbody>
                            ${activeVideo.map(a => {
                                const vSt = a.videoStatus || 'ROOM_CREATED';
                                const winMsg = a.videoJoinWindowOpen
                                    ? '<span class="badge badge-green">Join Window Open</span>'
                                    : `<span class="badge badge-amber">Opens ${MediAPI.esc(a.videoJoinWindowOpensAt || '15m prior')}</span>`;
                                return `
                                    <tr>
                                        <td><strong>${MediAPI.esc(a.appointmentCode)}</strong><br><span style="color:#0284c7;font-weight:700;">${MediAPI.esc(a.tokenCode)}</span></td>
                                        <td><strong>${MediAPI.esc(isDoc ? a.patientName : a.doctorName)}</strong><br><span style="font-size:0.75rem;color:#64748b;">${MediAPI.esc(isDoc ? ('Reason: ' + (a.reason || 'Online consult')) : (a.specialization + ' • Pay: ' + a.paymentStatus))}</span></td>
                                        <td>${MediAPI.esc(a.appointmentDate)}<br><strong>${MediAPI.esc(a.timeSlot)}</strong></td>
                                        <td>
                                            ${MediAPI.statusBadge(vSt)}
                                            ${a.patientInWaitingRoom ? '<span class="badge badge-teal">Waiting Room</span>' : ''}
                                            ${!isDoc ? `<div style="margin-top:4px;">${winMsg} ${a.patientConsentAccepted ? '<span class="badge badge-green">Consent OK</span>' : '<span class="badge badge-gray">Consent Needed</span>'}</div>` : `<div style="font-size:0.74rem;color:#475569;margin-top:4px;">Pay: ${MediAPI.esc(a.paymentStatus)}</div>`}
                                        </td>
                                        <td style="white-space:nowrap;">
                                            <button class="btn btn-sm btn-primary" onclick="VideoRoomModule.open(${a.appointmentId})">${isDoc ? (a.patientInWaitingRoom ? 'Admit &amp; Video Room' : 'Open Room') : 'Test &amp; Join Video'}</button>
                                            ${isDoc ? `<button class="btn btn-sm btn-outline" onclick="DocSlotModule.openRxModal(${a.appointmentId}, '${MediAPI.esc(a.patientName)}')">Digital Rx</button>` : ''}
                                            <button class="btn btn-sm btn-outline" onclick="DocSlotModule.viewVideoAuditModal(${a.appointmentId}, '${MediAPI.esc(a.appointmentCode)}')">Audit</button>
                                        </td>
                                    </tr>`;
                            }).join('')}
                        </tbody>
                    </table></div>
                `}
            </div>

            <div class="card">
                <div class="card-header"><div><div class="card-title">Video Consultation History</div><div class="card-subtitle">Completed, cancelled, expired, or failed online sessions &amp; HealthCard prescriptions</div></div></div>
                ${pastVideo.length === 0 ? MediAPI.emptyState('No historical video consultations yet', 'Finished or cancelled online consultations appear here.') : `
                    <div class="table-wrap"><table class="data-table">
                        <thead><tr><th>ID &amp; Token</th><th>${isDoc ? 'Patient' : 'Doctor'}</th><th>Date &amp; Slot</th><th>Appt / Video Status</th><th>Actions</th></tr></thead>
                        <tbody>
                            ${pastVideo.map(a => `
                                <tr>
                                    <td><strong>${MediAPI.esc(a.appointmentCode)}</strong> &bull; ${MediAPI.esc(a.tokenCode)}</td>
                                    <td><strong>${MediAPI.esc(isDoc ? a.patientName : a.doctorName)}</strong></td>
                                    <td>${MediAPI.esc(a.appointmentDate)} ${MediAPI.esc(a.timeSlot)}</td>
                                    <td>${MediAPI.statusBadge(a.status)} ${MediAPI.statusBadge(a.videoStatus || a.status)}</td>
                                    <td style="white-space:nowrap;">
                                        ${isDoc && a.status === 'COMPLETED' ? `<button class="btn btn-sm btn-outline" onclick="DocSlotModule.openRxModal(${a.appointmentId}, '${MediAPI.esc(a.patientName)}')">Digital Rx</button>` : ''}
                                        <button class="btn btn-sm btn-outline" onclick="DocSlotModule.viewVideoAuditModal(${a.appointmentId}, '${MediAPI.esc(a.appointmentCode)}')">Audit Trail</button>
                                    </td>
                                </tr>`).join('')}
                        </tbody>
                    </table></div>
                `}
            </div>
        `;
    },

    async viewVideoAuditModal(appointmentId, appointmentCode) {
        MediAPI.showModal(MediAPI.loading('Loading security & lifecycle audit trail...'));
        try {
            const res = await MediAPI.get(`api/video/${appointmentId}/audit`);
            const logs = res.data || [];
            MediAPI.showModal(`
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                    <div><h3 style="margin:0;">Consultation Audit Log</h3><div style="font-size:0.8rem;color:#64748b;">${MediAPI.esc(appointmentCode)}</div></div>
                    <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
                </div>
                ${logs.length === 0 ? MediAPI.emptyState('No audit events recorded yet', '') : `
                    <div class="table-wrap"><table class="data-table">
                        <thead><tr><th>Event</th><th>Actor</th><th>Transition</th><th>Details</th><th>Time</th></tr></thead>
                        <tbody>${logs.map(l => `
                            <tr>
                                <td><code>${MediAPI.esc(l.eventType)}</code></td>
                                <td>${MediAPI.esc(l.actorName || 'SYSTEM')} (${MediAPI.esc(l.actorRole || 'SYS')})</td>
                                <td>${MediAPI.esc(l.previousStatus || '—')} &rarr; <strong>${MediAPI.esc(l.newStatus || '—')}</strong></td>
                                <td style="font-size:0.78rem;">${MediAPI.esc(l.details)}</td>
                                <td style="font-size:0.74rem;white-space:nowrap;">${MediAPI.esc(l.createdAt)}</td>
                            </tr>`).join('')}
                        </tbody>
                    </table></div>
                `}
                <div style="display:flex;justify-content:flex-end;margin-top:12px;"><button class="btn btn-outline" onclick="MediAPI.closeModal()">Close</button></div>
            `);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
            MediAPI.closeModal();
        }
    },

    openRxModal(appointmentId, patientName) {
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <div><h3>Digital Prescription Workflow</h3><div style="font-size:0.8rem;color:#64748b;">Patient: ${MediAPI.esc(patientName)} &bull; Saved to HealthCard</div></div>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <div id="rxExistingBox" style="margin-bottom:10px;"></div>
            <form id="docStandaloneRxForm" style="display:grid;gap:10px;">
                <input type="hidden" id="rxEditIdInp" value="">
                <div><label class="field-label">Diagnosis / Clinical Notes</label><input class="input" id="rxDiagInp" placeholder="e.g., Acute Viral Fever" required></div>
                <div><label class="field-label">Medications Summary *</label><textarea class="input" id="rxMedsInp" placeholder="e.g., Paracetamol 500mg, Cetirizine 10mg" required></textarea></div>
                <div class="grid-2" style="gap:8px;">
                    <div><label class="field-label">Dosage Instructions</label><input class="input" id="rxDosageInp" placeholder="e.g., 1-0-1 after food"></div>
                    <div><label class="field-label">Duration</label><input class="input" id="rxDurationInp" placeholder="e.g., 5 days"></div>
                </div>
                <div class="grid-2" style="gap:8px;">
                    <div><label class="field-label">Follow-up Date</label><input type="date" class="input" id="rxFollowUpInp"></div>
                    <div><label class="field-label">Clinical Advice</label><input class="input" id="rxAdviceInp" placeholder="Hydration & rest"></div>
                </div>
                <div id="rxFileGroup"><label class="field-label">Optional Prescription File (.pdf / .png / .jpg / .txt)</label><input type="file" id="rxFileInp" accept=".pdf,.png,.jpg,.jpeg,.txt"></div>
                <label style="display:flex;align-items:center;gap:8px;font-size:0.82rem;background:#f0f9ff;padding:8px 10px;border-radius:10px;">
                    <input type="checkbox" id="rxConfirmChk" required>
                    <span>Doctor Review Confirmation: I reviewed and approve this digital prescription.</span>
                </label>
                <div style="display:flex;justify-content:flex-end;gap:10px;margin-top:6px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-primary" id="rxSubmitBtn">Confirm &amp; Sync to HealthCard</button>
                </div>
            </form>
        `);
        MediAPI.get(`api/video/${appointmentId}/prescriptions`).then(res => {
            const list = res.data || [];
            const box = document.getElementById('rxExistingBox');
            if (!box || list.length === 0) return;
            box.innerHTML = `<div style="font-size:0.8rem;font-weight:700;margin-bottom:4px;">Existing Prescriptions (${list.length}) &ndash; click Edit to modify</div>` +
                list.map(p => `
                    <div style="display:flex;justify-content:space-between;align-items:center;padding:6px 10px;border:1px solid #e2e8f0;border-radius:10px;margin-bottom:4px;font-size:0.78rem;background:#f8fafc;">
                        <span><strong>${MediAPI.esc(p.prescriptionCode)}</strong>: ${MediAPI.esc(p.medicationsSummary)}</span>
                        <button type="button" class="btn btn-sm btn-outline" data-editrx="${p.prescriptionId}">Edit</button>
                    </div>`).join('');
            box.querySelectorAll('[data-editrx]').forEach(btn => {
                btn.onclick = () => {
                    const p = list.find(x => x.prescriptionId === parseInt(btn.dataset.editrx, 10));
                    if (!p) return;
                    document.getElementById('rxEditIdInp').value = p.prescriptionId;
                    document.getElementById('rxDiagInp').value = p.diagnosisNotes || '';
                    document.getElementById('rxMedsInp').value = p.medicationsSummary || '';
                    document.getElementById('rxDosageInp').value = p.dosageInstructions || '';
                    document.getElementById('rxDurationInp').value = p.durationText || '';
                    document.getElementById('rxFollowUpInp').value = p.followUpDate || '';
                    document.getElementById('rxAdviceInp').value = p.clinicalAdvice || '';
                    document.getElementById('rxFileGroup').style.display = 'none';
                    document.getElementById('rxSubmitBtn').textContent = 'Update Confirmed Prescription';
                };
            });
        }).catch(() => {});

        document.getElementById('docStandaloneRxForm').onsubmit = async (e) => {
            e.preventDefault();
            if (!document.getElementById('rxConfirmChk').checked) {
                MediAPI.toast('Doctor review confirmation checkbox is required.', 'error');
                return;
            }
            const editId = document.getElementById('rxEditIdInp').value;
            try {
                if (editId) {
                    const res = await MediAPI.put(`api/video/${appointmentId}/prescription`, {
                        prescriptionId: parseInt(editId, 10),
                        diagnosisNotes: document.getElementById('rxDiagInp').value.trim(),
                        medicationsSummary: document.getElementById('rxMedsInp').value.trim(),
                        dosageInstructions: document.getElementById('rxDosageInp').value.trim(),
                        durationText: document.getElementById('rxDurationInp').value.trim(),
                        followUpDate: document.getElementById('rxFollowUpInp').value,
                        clinicalAdvice: document.getElementById('rxAdviceInp').value.trim()
                    });
                    MediAPI.closeModal();
                    MediAPI.toast(`Prescription ${res.data.prescriptionCode} updated & audited!`, 'success');
                } else {
                    const fd = new FormData();
                    fd.append('diagnosisNotes', document.getElementById('rxDiagInp').value.trim());
                    fd.append('medicationsSummary', document.getElementById('rxMedsInp').value.trim());
                    fd.append('dosageInstructions', document.getElementById('rxDosageInp').value.trim());
                    fd.append('durationText', document.getElementById('rxDurationInp').value.trim());
                    fd.append('followUpDate', document.getElementById('rxFollowUpInp').value);
                    fd.append('clinicalAdvice', document.getElementById('rxAdviceInp').value.trim());
                    fd.append('doctorConfirmed', 'true');
                    const fEl = document.getElementById('rxFileInp');
                    if (fEl && fEl.files.length > 0) fd.append('file', fEl.files[0]);
                    const res = await MediAPI.post(`api/video/${appointmentId}/prescription`, fd);
                    MediAPI.closeModal();
                    MediAPI.toast(`Digital Rx ${res.data.prescriptionCode} confirmed & linked to Patient HealthCard!`, 'success');
                }
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };
    },

    async docAction(appointmentId, action, doctorNotes = null) {
        try {
            await MediAPI.post(`api/docslot/doctor-queue/${appointmentId}/action`, { action, doctorNotes });
            MediAPI.toast(`Consultation status updated (${action}).`, 'success');
            AppShell.refreshNotifications();
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    completeConsultation(appointmentId) {
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <h3>Complete Consultation</h3>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <form id="dsCompleteForm" style="display:flex;flex-direction:column;gap:12px;">
                <div><label class="field-label">Consultation Notes</label><textarea class="input" id="dsDocNotes" placeholder="Visit summary..."></textarea></div>
                <div style="display:flex;justify-content:flex-end;gap:10px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-success">Complete &amp; Advance Queue</button>
                </div>
            </form>
        `);
        document.getElementById('dsCompleteForm').onsubmit = async (e) => {
            e.preventDefault();
            const notes = document.getElementById('dsDocNotes').value.trim();
            MediAPI.closeModal();
            await this.docAction(appointmentId, 'COMPLETE', notes);
        };
    },

    async renderDoctorAvailability() {
        const body = document.getElementById('dsBody');
        body.innerHTML = MediAPI.loading('Loading availability schedule...');
        try {
            const res = await MediAPI.get('api/docslot/availability');
            const doc = res.data.doctor || {};
            const windows = res.data.windows || [];
            const dayNames = ['', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
            const byDay = {};
            windows.forEach(w => { byDay[w.dayOfWeek] = w; });

            body.innerHTML = `
                <div class="card">
                    <div class="card-header">
                        <div><div class="card-title">Doctor Availability &amp; Consultation Duration</div><div class="card-subtitle">Queue waiting-time estimates use your configured slot duration</div></div>
                        <label style="display:flex;align-items:center;gap:8px;font-size:0.86rem;cursor:pointer;">
                            <input type="checkbox" id="docGlobalAvail" ${doc.isAvailable ? 'checked' : ''}>
                            <span><strong>Accepting New Bookings</strong></span>
                        </label>
                    </div>
                    <form id="docAvailForm">
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>Day</th><th>Active</th><th>Start Time</th><th>End Time</th><th>Duration / Slot</th></tr></thead>
                            <tbody>
                                ${[1,2,3,4,5,6,7].map(d => {
                                    const w = byDay[d] || { dayOfWeek: d, isActive: false, startTime: '09:00', endTime: '13:00', slotDurationMinutes: 30 };
                                    return `<tr data-day="${d}">
                                        <td><strong>${dayNames[d]}</strong></td>
                                        <td><input type="checkbox" class="day-active" ${w.isActive ? 'checked' : ''}></td>
                                        <td><input type="time" class="input day-start" value="${w.startTime}" style="width:130px;"></td>
                                        <td><input type="time" class="input day-end" value="${w.endTime}" style="width:130px;"></td>
                                        <td><select class="input day-dur" style="width:120px;">
                                            ${[10,15,20,30,45,60].map(m => `<option value="${m}" ${w.slotDurationMinutes === m ? 'selected' : ''}>${m} mins</option>`).join('')}
                                        </select></td>
                                    </tr>`;
                                }).join('')}
                            </tbody>
                        </table></div>
                        <div style="display:flex;justify-content:flex-end;margin-top:16px;">
                            <button type="submit" class="btn btn-primary">Save Availability Calendar</button>
                        </div>
                    </form>
                </div>
            `;
            document.getElementById('docAvailForm').onsubmit = async (e) => {
                e.preventDefault();
                const isAvailable = document.getElementById('docGlobalAvail').checked;
                const payloadWindows = [];
                body.querySelectorAll('tr[data-day]').forEach(tr => {
                    payloadWindows.push({
                        dayOfWeek: parseInt(tr.dataset.day, 10),
                        isActive: tr.querySelector('.day-active').checked,
                        startTime: tr.querySelector('.day-start').value,
                        endTime: tr.querySelector('.day-end').value,
                        slotDurationMinutes: parseInt(tr.querySelector('.day-dur').value, 10)
                    });
                });
                try {
                    await MediAPI.put('api/docslot/availability', { isAvailable, windows: payloadWindows });
                    MediAPI.toast('Doctor availability & slot duration updated.', 'success');
                } catch (err) {
                    MediAPI.toast(err.message, 'error');
                }
            };
        } catch (err) {
            body.innerHTML = MediAPI.emptyState('Unable to load availability', err.message);
        }
    },

    startCountdowns() {
        const tick = () => {
            document.querySelectorAll('.countdown-text[data-expiry]').forEach(el => {
                const raw = el.dataset.expiry.replace(' ', 'T');
                const target = new Date(raw).getTime();
                if (isNaN(target)) return;
                const diffSec = Math.max(0, Math.floor((target - Date.now()) / 1000));
                if (diffSec <= 0) {
                    el.textContent = 'Expired';
                    el.style.color = '#e11d48';
                    return;
                }
                const hrs = Math.floor(diffSec / 3600);
                const mins = Math.floor((diffSec % 3600) / 60);
                const secs = diffSec % 60;
                el.textContent = hrs > 0
                    ? `${hrs}h ${String(mins).padStart(2,'0')}m ${String(secs).padStart(2,'0')}s`
                    : `${String(mins).padStart(2,'0')}m ${String(secs).padStart(2,'0')}s`;
            });
        };
        tick();
        this.countdownInterval = setInterval(tick, 1000);
    }
};
