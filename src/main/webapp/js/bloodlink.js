/**
 * Module 3: BloodLink – Smart Blood Donor Network (Consent & Privacy Protected)
 */
window.BloodLinkModule = {
    activeTab: 'requests',
    filters: { bloodGroup: 'ALL', city: '', emergencyOnly: false },

    async render(container, user) {
        container.innerHTML = MediAPI.loading('Loading BloodLink Network...');
        try {
            const [reqsRes, donorsRes] = await Promise.all([
                MediAPI.get(`api/bloodlink/requests?bloodGroup=${encodeURIComponent(this.filters.bloodGroup)}&city=${encodeURIComponent(this.filters.city)}&emergencyOnly=${this.filters.emergencyOnly}`),
                MediAPI.get(`api/bloodlink/donors?bloodGroup=${encodeURIComponent(this.filters.bloodGroup)}&city=${encodeURIComponent(this.filters.city)}`)
            ]);
            const requests = reqsRes.data || [];
            const donors = donorsRes.data || [];
            const emergCount = requests.filter(r => r.isEmergency && r.status === 'PENDING').length;

            container.innerHTML = `
                <div class="hero-banner" style="background:linear-gradient(135deg, #be123c 0%, #9f1239 40%, #0369a1 100%);">
                    <div>
                        <h1>BloodLink – Smart Blood Donor Network</h1>
                        <p>Emergency blood coordination with strict donor privacy protection and explicit consent-based contact sharing.</p>
                    </div>
                    <div class="hero-banner-actions">
                        <button class="btn btn-white" id="blCreateReqBtn">+ Submit Blood Request</button>
                    </div>
                </div>

                <div class="stats-grid">
                    <div class="stat-card"><div><div class="stat-label">Emergency Requests</div><div class="stat-value" style="color:var(--danger-600);">${emergCount}</div><div class="stat-sub">Flagged Critical / Urgent</div></div><div class="stat-icon icon-red"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"/></svg></div></div>
                    <div class="stat-card"><div><div class="stat-label">Total Active Requests</div><div class="stat-value">${requests.filter(r => r.status === 'PENDING' || r.status === 'ACCEPTED').length}</div><div class="stat-sub">Never auto-confirmed</div></div><div class="stat-icon icon-amber"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M12 2.69l5.66 5.66a8 8 0 1 1-11.31 0z"/></svg></div></div>
                    <div class="stat-card"><div><div class="stat-label">Matched Donors</div><div class="stat-value">${donors.length}</div><div class="stat-sub">${donors.filter(d => d.availabilityStatus === 'AVAILABLE').length} currently available</div></div><div class="stat-icon icon-teal"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/></svg></div></div>
                </div>

                <div class="card">
                    <div class="form-grid" style="align-items:end;">
                        <div>
                            <label class="field-label">Blood Group</label>
                            <select id="blBgFilter" class="input">
                                <option value="ALL">All Blood Groups</option>
                                ${['O+','O-','A+','A-','B+','B-','AB+','AB-'].map(bg => `<option value="${bg}" ${this.filters.bloodGroup === bg ? 'selected' : ''}>${bg}</option>`).join('')}
                            </select>
                        </div>
                        <div>
                            <label class="field-label">Location / City</label>
                            <input type="text" id="blCityFilter" class="input" placeholder="e.g., Bengaluru, Mumbai" value="${MediAPI.esc(this.filters.city)}">
                        </div>
                        <div style="display:flex;align-items:center;height:42px;">
                            <label class="checkbox-label">
                                <input type="checkbox" id="blEmergFilter" ${this.filters.emergencyOnly ? 'checked' : ''}>
                                <span>Emergency Requests Only</span>
                            </label>
                        </div>
                        <div><button class="btn btn-primary" style="width:100%;" id="blFilterBtn">Search Network</button></div>
                    </div>
                </div>

                <div class="pill-tabs">
                    <button class="pill-tab ${this.activeTab === 'requests' ? 'active' : ''}" data-bltab="requests">Blood Requests &amp; Emergency Board (${requests.length})</button>
                    <button class="pill-tab ${this.activeTab === 'donors' ? 'active' : ''}" data-bltab="donors">Donor Directory (${donors.length})</button>
                    <button class="pill-tab ${this.activeTab === 'matches' ? 'active' : ''}" data-bltab="matches">Smart Availability Match</button>
                    ${user.role === 'DONOR' ? `<button class="pill-tab ${this.activeTab === 'calendar' ? 'active' : ''}" data-bltab="calendar">My Availability Calendar &amp; Inbox</button>` : ''}
                    ${user.role === 'DONOR' ? `<button class="pill-tab ${this.activeTab === 'mydonor' ? 'active' : ''}" data-bltab="mydonor">My Donor Profile &amp; History</button>` : ''}
                </div>

                <div id="blBody"></div>
            `;

            document.getElementById('blCreateReqBtn').onclick = () => this.openCreateRequestModal(user);
            document.getElementById('blFilterBtn').onclick = () => {
                this.filters.bloodGroup = document.getElementById('blBgFilter').value;
                this.filters.city = document.getElementById('blCityFilter').value.trim();
                this.filters.emergencyOnly = document.getElementById('blEmergFilter').checked;
                this.render(container, user);
            };
            container.querySelectorAll('[data-bltab]').forEach(btn => {
                btn.onclick = () => {
                    this.activeTab = btn.dataset.bltab;
                    this.render(container, user);
                };
            });

            if (this.activeTab === 'requests') {
                this.renderRequests(requests, user);
            } else if (this.activeTab === 'donors') {
                this.renderDonors(donors);
            } else if (this.activeTab === 'matches') {
                this.renderSmartMatches();
            } else if (this.activeTab === 'calendar') {
                this.renderDonorCalendar(user);
            } else {
                this.renderMyDonorProfile(user);
            }
        } catch (err) {
            container.innerHTML = `<div class="card">${MediAPI.emptyState('BloodLink Error', err.message)}</div>`;
        }
    },

    renderRequests(requests, user) {
        const body = document.getElementById('blBody');
        body.innerHTML = `
            <div class="card">
                <div class="card-header">
                    <div>
                        <div class="card-title">Blood Requests &amp; Emergency Dashboard</div>
                        <div class="card-subtitle">Requests remain Pending until verified donor/blood-bank confirmation</div>
                    </div>
                </div>
                ${requests.length === 0 ? MediAPI.emptyState('No blood requests match filters', 'Submit a request or broaden your city/blood group filter.') : `
                    <div style="display:flex;flex-direction:column;gap:12px;">
                        ${requests.map(r => `
                            <div style="padding:16px 18px;border:1px solid ${r.isEmergency ? '#fecdd3' : 'var(--border-light)'};border-left:5px solid ${r.isEmergency ? 'var(--danger-600)' : 'var(--primary-500)'};border-radius:14px;background:${r.isEmergency ? '#fff8f9' : '#fff'};">
                                <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:12px;flex-wrap:wrap;">
                                    <div>
                                        <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;margin-bottom:6px;">
                                            <span class="badge badge-red" style="font-size:0.84rem;">${MediAPI.esc(r.bloodGroupNeeded)} • ${r.unitsNeeded} Unit(s)</span>
                                            ${r.isEmergency ? '<span class="badge badge-emergency">EMERGENCY</span>' : ''}
                                            ${MediAPI.statusBadge(r.urgencyLevel)}
                                            ${MediAPI.statusBadge(r.status)}
                                        </div>
                                        <h4 style="font-size:1.02rem;margin-bottom:3px;">${MediAPI.esc(r.hospitalName)} — ${MediAPI.esc(r.city)}</h4>
                                        <div style="font-size:0.84rem;color:var(--text-secondary);">
                                            Patient: <strong>${MediAPI.esc(r.patientName)}</strong> • Needed By: <strong>${MediAPI.esc(r.neededByDate)}</strong> • Contact: ${MediAPI.esc(r.contactPhone)}
                                        </div>
                                        ${r.notes ? `<div style="font-size:0.82rem;color:var(--text-muted);margin-top:4px;">${MediAPI.esc(r.notes)}</div>` : ''}
                                    </div>
                                    <div style="display:flex;flex-direction:column;align-items:flex-end;gap:8px;">
                                        <div style="display:flex;gap:8px;flex-wrap:wrap;">
                                            <button class="btn btn-sm btn-outline" onclick="BloodLinkModule.viewResponses(${r.requestId})">Responses (${r.responseCount})</button>
                                            <button class="btn btn-sm btn-outline" onclick="BloodLinkModule.openReportAbuseModal(null, ${r.requestId})">Report</button>
                                            ${user.role === 'DONOR' ? `<button class="btn btn-sm btn-primary" onclick="BloodLinkModule.openRespondModal(${r.requestId}, '${MediAPI.esc(r.bloodGroupNeeded)}', '${MediAPI.esc(r.hospitalName)}')">${r.myResponseStatus ? 'Update Response' : 'Respond as Donor'}</button>` : ''}
                                        </div>
                                        ${(user.role === 'ADMIN' || r.requesterUserId === user.userId) && r.status !== 'COMPLETED' ? `
                                            <div style="display:flex;gap:6px;">
                                                ${r.status === 'PENDING' ? `<button class="btn btn-sm btn-success" onclick="BloodLinkModule.updateReqStatus(${r.requestId}, 'ACCEPTED')">Accept</button>` : ''}
                                                <button class="btn btn-sm btn-primary" onclick="BloodLinkModule.updateReqStatus(${r.requestId}, 'COMPLETED')">Mark Completed</button>
                                                <button class="btn btn-sm btn-outline" onclick="BloodLinkModule.updateReqStatus(${r.requestId}, 'REJECTED')">Reject</button>
                                            </div>
                                        ` : ''}
                                    </div>
                                </div>
                            </div>
                        `).join('')}
                    </div>
                `}
            </div>
        `;
    },

    renderDonors(donors) {
        const body = document.getElementById('blBody');
        body.innerHTML = `
            <div class="card">
                <div class="card-header">
                    <div>
                        <div class="card-title">Registered Blood Donors</div>
                        <div class="card-subtitle">Donor personal phone/email is masked unless the donor has explicitly enabled contact sharing</div>
                    </div>
                </div>
                ${donors.length === 0 ? MediAPI.emptyState('No donors found', 'Try searching another city or blood group.') : `
                    <div class="table-wrap">
                        <table class="data-table">
                            <thead><tr><th>Donor</th><th>Blood Group</th><th>City</th><th>Availability</th><th>Donations</th><th>Contact (Consent-Protected)</th></tr></thead>
                            <tbody>
                                ${donors.map(d => `
                                    <tr>
                                        <td><strong>${MediAPI.esc(d.fullName)}</strong></td>
                                        <td><span class="badge badge-red">${MediAPI.esc(d.bloodGroup)}</span></td>
                                        <td>${MediAPI.esc(d.city)}</td>
                                        <td>${MediAPI.statusBadge(d.availabilityStatus)}</td>
                                        <td>${d.totalDonations}</td>
                                        <td>
                                            ${d.contactProtected
                                                ? `<span class="badge badge-gray">Protected (Consent Required)</span>`
                                                : `<span class="badge badge-green">Consented</span> <strong>${MediAPI.esc(d.phone)}</strong>`
                                            }
                                        </td>
                                    </tr>
                                `).join('')}
                            </tbody>
                        </table>
                    </div>
                `}
            </div>
        `;
    },

    async renderMyDonorProfile(user) {
        const body = document.getElementById('blBody');
        body.innerHTML = MediAPI.loading('Loading donor profile...');
        try {
            const res = await MediAPI.get('api/bloodlink/my-profile');
            const dn = res.data.donor || {};
            const history = res.data.history || [];
            body.innerHTML = `
                <div class="grid-2">
                    <div class="card">
                        <div class="card-header"><div class="card-title">My Donor Eligibility &amp; Consent</div></div>
                        <form id="donorFullProfileForm" style="display:flex;flex-direction:column;gap:12px;">
                            <div class="form-grid">
                                <div>
                                    <label class="field-label">Blood Group *</label>
                                    <select class="input" name="bloodGroup" required>
                                        ${['O+','O-','A+','A-','B+','B-','AB+','AB-'].map(bg => `<option value="${bg}" ${dn.bloodGroup === bg ? 'selected' : ''}>${bg}</option>`).join('')}
                                    </select>
                                </div>
                                <div>
                                    <label class="field-label">Availability Status *</label>
                                    <select class="input" name="availabilityStatus">
                                        <option value="AVAILABLE" ${dn.availabilityStatus === 'AVAILABLE' ? 'selected' : ''}>Available</option>
                                        <option value="UNAVAILABLE" ${dn.availabilityStatus === 'UNAVAILABLE' ? 'selected' : ''}>Unavailable</option>
                                        <option value="RECENTLY_DONATED" ${dn.availabilityStatus === 'RECENTLY_DONATED' ? 'selected' : ''}>Recently Donated</option>
                                    </select>
                                </div>
                                <div><label class="field-label">City *</label><input class="input" name="city" value="${MediAPI.esc(dn.city || '')}" required></div>
                                <div><label class="field-label">State</label><input class="input" name="state" value="${MediAPI.esc(dn.state || '')}"></div>
                                <div><label class="field-label">Age</label><input class="input" type="number" name="age" min="18" max="65" value="${dn.age || ''}"></div>
                                <div><label class="field-label">Weight (kg)</label><input class="input" type="number" step="0.1" name="weightKg" value="${dn.weightKg || ''}"></div>
                            </div>
                            <div><label class="field-label">Address</label><input class="input" name="address" value="${MediAPI.esc(dn.address || '')}"></div>
                            <div><label class="field-label">Eligibility Notes</label><input class="input" name="medicalEligibilityNotes" value="${MediAPI.esc(dn.medicalEligibilityNotes || '')}"></div>
                            <label class="checkbox-label">
                                <input type="checkbox" name="consentContactSharing" ${dn.consentContactSharing ? 'checked' : ''}>
                                <span>I consent to sharing my phone number with verified BloodLink requesters</span>
                            </label>
                            <button type="submit" class="btn btn-primary">Save Donor Profile</button>
                        </form>
                    </div>
                    <div class="card">
                        <div class="card-header"><div class="card-title">Contribution History (${dn.totalDonations || 0} Donations)</div></div>
                        ${history.length === 0 ? MediAPI.emptyState('No responses yet', 'Respond to open blood requests to help patients in need.') : `
                            <div class="table-wrap"><table class="data-table">
                                <thead><tr><th>Hospital</th><th>Group</th><th>My Response</th><th>Request Status</th></tr></thead>
                                <tbody>${history.map(h => `
                                    <tr>
                                        <td><strong>${MediAPI.esc(h.hospitalName)}</strong><br><span style="font-size:0.76rem;color:var(--text-muted);">${MediAPI.esc(h.city)}</span></td>
                                        <td><span class="badge badge-red">${MediAPI.esc(h.bloodGroupNeeded)}</span></td>
                                        <td>${MediAPI.statusBadge(h.responseStatus)}</td>
                                        <td>${MediAPI.statusBadge(h.requestStatus)}</td>
                                    </tr>`).join('')}
                                </tbody></table></div>
                        `}
                    </div>
                </div>
            `;
            document.getElementById('donorFullProfileForm').onsubmit = async (e) => {
                e.preventDefault();
                const fd = new FormData(e.target);
                const payload = Object.fromEntries(fd.entries());
                payload.consentContactSharing = e.target.querySelector('[name="consentContactSharing"]').checked;
                try {
                    await MediAPI.put('api/bloodlink/donor-profile', payload);
                    MediAPI.toast('Donor profile updated.', 'success');
                } catch (err) {
                    MediAPI.toast(err.message, 'error');
                }
            };
        } catch (err) {
            body.innerHTML = MediAPI.emptyState('Error loading profile', err.message);
        }
    },

    openCreateRequestModal(user) {
        const today = new Date().toISOString().slice(0, 10);
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <h3>Submit Blood Request</h3>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <form id="createBloodReqForm" style="display:flex;flex-direction:column;gap:12px;">
                <div class="form-grid">
                    <div><label class="field-label">Patient Name *</label><input class="input" name="patientName" required></div>
                    <div>
                        <label class="field-label">Blood Group Needed *</label>
                        <select class="input" name="bloodGroupNeeded" required>
                            <option value="">Select Group</option>
                            ${['O+','O-','A+','A-','B+','B-','AB+','AB-'].map(bg => `<option value="${bg}">${bg}</option>`).join('')}
                        </select>
                    </div>
                    <div><label class="field-label">Units Needed *</label><input class="input" type="number" name="unitsNeeded" min="1" max="20" value="1" required></div>
                    <div><label class="field-label">Needed By Date *</label><input class="input" type="date" name="neededByDate" min="${today}" value="${today}" required></div>
                    <div><label class="field-label">Hospital Name *</label><input class="input" name="hospitalName" required></div>
                    <div><label class="field-label">City *</label><input class="input" name="city" required></div>
                    <div><label class="field-label">Contact Phone *</label><input class="input" name="contactPhone" value="${MediAPI.esc(user.phone || '')}" required></div>
                    <div>
                        <label class="field-label">Priority / Urgency</label>
                        <select class="input" name="urgencyLevel">
                            <option value="NORMAL">Normal</option>
                            <option value="URGENT">Urgent</option>
                            <option value="CRITICAL_EMERGENCY">Critical Emergency</option>
                        </select>
                    </div>
                </div>
                <label class="checkbox-label">
                    <input type="checkbox" name="isEmergency">
                    <span><strong>Flag as Emergency Blood Request</strong> (Alerts compatible available donors)</span>
                </label>
                <div><label class="field-label">Clinical / Coordination Notes</label><textarea class="input" name="notes"></textarea></div>
                <div style="display:flex;justify-content:flex-end;gap:10px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-danger">Submit Request</button>
                </div>
            </form>
        `);
        document.getElementById('createBloodReqForm').onsubmit = async (e) => {
            e.preventDefault();
            const fd = new FormData(e.target);
            const payload = Object.fromEntries(fd.entries());
            payload.unitsNeeded = parseInt(payload.unitsNeeded, 10);
            payload.isEmergency = e.target.querySelector('[name="isEmergency"]').checked;
            try {
                await MediAPI.post('api/bloodlink/requests', payload);
                MediAPI.closeModal();
                MediAPI.toast('Blood request submitted & compatible donors notified.', 'success');
                this.render(document.getElementById('pageContent'), AppShell.currentUser);
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };
    },

    openRespondModal(requestId, bg, hospital) {
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <h3>Respond to ${MediAPI.esc(bg)} Request</h3>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <p style="font-size:0.86rem;color:var(--text-secondary);margin-bottom:12px;">Hospital: <strong>${MediAPI.esc(hospital)}</strong></p>
            <form id="donorRespondForm" style="display:flex;flex-direction:column;gap:12px;">
                <div>
                    <label class="field-label">Response Status</label>
                    <select class="input" id="respStatus">
                        <option value="INTERESTED">Interested (Available to Coordinate)</option>
                        <option value="ACCEPTED">Accepted (Confirmed Willingness)</option>
                        <option value="COMPLETED">Donation Completed</option>
                        <option value="DECLINED">Decline</option>
                    </select>
                </div>
                <label class="checkbox-label">
                    <input type="checkbox" id="respConsent" checked>
                    <span>I consent to share my contact details with this requester</span>
                </label>
                <div><label class="field-label">Message to Requester</label><textarea class="input" id="respMessage" placeholder="Share preferred time or readiness..."></textarea></div>
                <div style="display:flex;justify-content:flex-end;gap:10px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-primary">Submit Response</button>
                </div>
            </form>
        `);
        document.getElementById('donorRespondForm').onsubmit = async (e) => {
            e.preventDefault();
            try {
                await MediAPI.post(`api/bloodlink/requests/${requestId}/respond`, {
                    responseStatus: document.getElementById('respStatus').value,
                    consentShared: document.getElementById('respConsent').checked,
                    message: document.getElementById('respMessage').value.trim()
                });
                MediAPI.closeModal();
                MediAPI.toast('Response recorded!', 'success');
                this.render(document.getElementById('pageContent'), AppShell.currentUser);
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };
    },

    async viewResponses(requestId) {
        MediAPI.showModal(MediAPI.loading('Loading donor responses...'));
        try {
            const res = await MediAPI.get(`api/bloodlink/requests/${requestId}/responses`);
            const list = res.data || [];
            MediAPI.showModal(`
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                    <h3>Donor Responses (#${requestId})</h3>
                    <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
                </div>
                ${list.length === 0 ? MediAPI.emptyState('No donor responses yet', 'Compatible donors have been alerted.') : `
                    <div style="display:flex;flex-direction:column;gap:10px;">
                        ${list.map(r => `
                            <div style="padding:12px;border:1px solid var(--border-light);border-radius:12px;">
                                <div style="display:flex;justify-content:space-between;align-items:center;">
                                    <strong>${MediAPI.esc(r.donorName)} <span class="badge badge-red">${MediAPI.esc(r.bloodGroup)}</span></strong>
                                    ${MediAPI.statusBadge(r.responseStatus)}
                                </div>
                                <div style="font-size:0.82rem;color:var(--text-secondary);margin-top:4px;">
                                    City: ${MediAPI.esc(r.city)} • Phone: <strong>${MediAPI.esc(r.phone)}</strong>
                                </div>
                                ${r.message ? `<div style="font-size:0.82rem;margin-top:4px;">"${MediAPI.esc(r.message)}"</div>` : ''}
                            </div>
                        `).join('')}
                    </div>
                `}
            `);
        } catch (err) {
            MediAPI.closeModal();
            MediAPI.toast(err.message, 'error');
        }
    },

    async updateReqStatus(requestId, status) {
        try {
            await MediAPI.put(`api/bloodlink/requests/${requestId}/status`, { status });
            MediAPI.toast(`Blood request marked as ${status}.`, 'success');
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    async renderSmartMatches() {
        const body = document.getElementById('blBody');
        body.innerHTML = MediAPI.loading('Finding privacy-protected eligible donor matches...');
        try {
            const today = new Date().toISOString().slice(0, 10);
            const res = await MediAPI.get(`api/blood/eligible-matches?bloodGroup=${encodeURIComponent(this.filters.bloodGroup)}&city=${encodeURIComponent(this.filters.city)}&neededDate=${today}`);
            const list = res.data || [];
            body.innerHTML = `
                <div class="card">
                    <div class="card-header">
                        <div>
                            <div class="card-title">Privacy-Preserving Smart Donor Availability Matches (${list.length})</div>
                            <div class="card-subtitle">Matches combine blood group, area, availability calendar &amp; donor frequency preferences. Contact remains private until explicit donor consent.</div>
                        </div>
                    </div>
                    <div style="padding:10px 14px;border-radius:10px;background:#fffbeb;border:1px solid #fde68a;font-size:0.8rem;color:#92400e;margin-bottom:12px;">
                        Note: Donor availability never certifies medical donation eligibility; clinical blood bank screening is mandatory prior to donation.
                    </div>
                    ${list.length === 0 ? MediAPI.emptyState('No active donor availability matches for selected criteria', 'Submit a request or broaden city/blood group filters.') : `
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>Donor Reference</th><th>Blood Group</th><th>City / Area</th><th>Calendar Window</th><th>Privacy &amp; Screening</th><th>Action</th></tr></thead>
                            <tbody>${list.map(d => `
                                <tr>
                                    <td><strong>${MediAPI.esc(d.donorDisplay)}</strong></td>
                                    <td><span class="badge badge-red">${MediAPI.esc(d.bloodGroup)}</span></td>
                                    <td>${MediAPI.esc(d.city)}</td>
                                    <td>${d.calendarDate ? `<strong>${MediAPI.esc(d.calendarDate)}</strong> ${d.startTime ? `(${MediAPI.esc(d.startTime)}-${MediAPI.esc(d.endTime || '')})` : '(Full Day)'}` : 'General Available'}</td>
                                    <td style="font-size:0.78rem;">${MediAPI.esc(d.contactStatus)}<br><span style="color:#64748b;">${d.isMedicallyScreened ? 'Screened' : 'Clinic Screening Required'}</span></td>
                                    <td><button class="btn btn-sm btn-outline" onclick="BloodLinkModule.openReportAbuseModal(${d.donorId}, null)">Report</button></td>
                                </tr>`).join('')}
                            </tbody>
                        </table></div>
                    `}
                </div>
            `;
        } catch (err) {
            body.innerHTML = MediAPI.emptyState('Error matching donors', err.message);
        }
    },

    async renderDonorCalendar(user) {
        const body = document.getElementById('blBody');
        body.innerHTML = MediAPI.loading('Loading Donor Availability Calendar & Inbox...');
        try {
            const res = await MediAPI.get('api/donors/availability');
            const d = res.data || {};
            const cal = d.calendar || [];
            const prefs = d.preferences || {};
            const inbox = d.requestInbox || [];
            const today = new Date().toISOString().slice(0, 10);

            body.innerHTML = `
                <div style="padding:12px 16px;border-radius:12px;background:#fffbeb;border:1px solid #fde68a;color:#92400e;font-size:0.82rem;margin-bottom:16px;">
                    <strong>Important Medical Notice:</strong> ${MediAPI.esc(d.eligibilityDisclaimer || 'Availability settings control notifications only and do not establish medical eligibility.')}
                </div>

                <div class="grid-2">
                    <div class="card">
                        <div class="card-header"><div><div class="card-title">Schedule Availability Dates &amp; Windows</div><div class="card-subtitle">Status: ${MediAPI.statusBadge(d.availabilityStatus || 'AVAILABLE')} (Asia/Kolkata)</div></div></div>
                        <form id="donorCalAddForm" style="display:grid;gap:10px;">
                            <div class="form-grid">
                                <div><label class="field-label">Date *</label><input type="date" id="dcDate" class="input" min="${today}" value="${today}" required></div>
                                <div><label class="field-label">Status *</label>
                                    <select id="dcStatus" class="input">
                                        <option value="AVAILABLE">Available</option>
                                        <option value="UNAVAILABLE">Unavailable</option>
                                        <option value="TEMPORARILY_UNAVAILABLE">Temporarily Unavailable</option>
                                        <option value="PAUSED">Paused</option>
                                    </select>
                                </div>
                                <div><label class="field-label">Start Time (Optional)</label><input type="time" id="dcStart" class="input"></div>
                                <div><label class="field-label">End Time (Optional)</label><input type="time" id="dcEnd" class="input"></div>
                            </div>
                            <div><label class="field-label">Note</label><input type="text" id="dcNote" class="input" placeholder="e.g., Evening clinic area only"></div>
                            <button type="submit" class="btn btn-primary">Save Calendar Availability</button>
                        </form>
                        <div style="margin-top:16px;">
                            <div style="font-weight:700;font-size:0.88rem;margin-bottom:8px;">Upcoming Availability Slots (${cal.length})</div>
                            ${cal.length === 0 ? MediAPI.emptyState('No future availability dates scheduled', '') : `
                                <div class="table-wrap"><table class="data-table">
                                    <thead><tr><th>Date</th><th>Window</th><th>Status</th><th>Action</th></tr></thead>
                                    <tbody>${cal.map(s => `
                                        <tr>
                                            <td><strong>${MediAPI.esc(s.availableDate)}</strong></td>
                                            <td>${s.startTime ? `${MediAPI.esc(s.startTime)} - ${MediAPI.esc(s.endTime || '')}` : 'All Day'}</td>
                                            <td>${MediAPI.statusBadge(s.status)}</td>
                                            <td><button class="btn btn-sm btn-danger" onclick="BloodLinkModule.deleteCalSlot(${s.availabilityId})">Remove</button></td>
                                        </tr>`).join('')}
                                    </tbody>
                                </table></div>
                            `}
                        </div>
                    </div>

                    <div class="card">
                        <div class="card-header"><div class="card-title">Privacy, Frequency Limits &amp; Notifications</div></div>
                        <form id="donorPrefForm" style="display:grid;gap:10px;">
                            <div class="form-grid">
                                <div><label class="field-label">Global Status</label>
                                    <select id="dpGlobalStatus" class="input">
                                        ${['AVAILABLE','UNAVAILABLE','TEMPORARILY_UNAVAILABLE','PAUSED'].map(st => `<option value="${st}" ${d.availabilityStatus === st ? 'selected' : ''}>${st.replace(/_/g, ' ')}</option>`).join('')}
                                    </select>
                                </div>
                                <div><label class="field-label">Preferred Service City</label><input type="text" id="dpArea" class="input" value="${MediAPI.esc(prefs.preferredRequestArea || d.city || '')}"></div>
                                <div><label class="field-label">Max Alerts per Period</label><input type="number" id="dpMax" class="input" min="1" max="20" value="${prefs.maxRequestsPerPeriod ?? 3}"></div>
                                <div><label class="field-label">Period (Days)</label><input type="number" id="dpDays" class="input" min="1" max="30" value="${prefs.periodDays ?? 7}"></div>
                            </div>
                            <label class="checkbox-label"><input type="checkbox" id="dpNotifEn" ${prefs.requestNotificationsEnabled !== false ? 'checked' : ''}><span>Receive matching blood request alerts</span></label>
                            <label class="checkbox-label"><input type="checkbox" id="dpExpRem" ${prefs.expiryReminderEnabled !== false ? 'checked' : ''}><span>Notify before availability expires</span></label>
                            <div style="display:flex;gap:8px;flex-wrap:wrap;">
                                <button type="submit" class="btn btn-primary">Save Privacy &amp; Limits</button>
                                <button type="button" class="btn btn-outline" id="dpWithdrawBtn" style="color:#be123c;border-color:#fecdd3;">Withdraw Contact Consent</button>
                            </div>
                        </form>

                        <div style="margin-top:16px;padding-top:12px;border-top:1px solid #e2e8f0;">
                            <div style="font-weight:700;font-size:0.88rem;margin-bottom:8px;">Blood Request Notifications Inbox (${inbox.length})</div>
                            ${inbox.length === 0 ? MediAPI.emptyState('Inbox empty', 'Compatible blood request alerts appear here without revealing your phone.') : `
                                <div style="display:grid;gap:8px;">${inbox.map(item => `
                                    <div style="padding:10px;border:1px solid #e2e8f0;border-radius:10px;font-size:0.8rem;">
                                        <div style="display:flex;justify-content:space-between;align-items:center;">
                                            <strong>${MediAPI.esc(item.bloodGroupNeeded)} &bull; ${MediAPI.esc(item.hospitalName)}</strong>
                                            ${MediAPI.statusBadge(item.responseStatus)}
                                        </div>
                                        <div style="color:#64748b;margin:4px 0;">${MediAPI.esc(item.city)} &bull; Need by ${MediAPI.esc(item.neededByDate)}</div>
                                        <div style="display:flex;gap:6px;flex-wrap:wrap;">
                                            <button class="btn btn-sm btn-success" onclick="BloodLinkModule.inboxRespond(${item.requestId}, 'ACCEPTED', true)">Accept &amp; Consent Contact</button>
                                            <button class="btn btn-sm btn-outline" onclick="BloodLinkModule.inboxRespond(${item.requestId}, 'DECLINED', false)">Decline</button>
                                        </div>
                                    </div>`).join('')}
                                </div>
                            `}
                        </div>
                    </div>
                </div>
            `;

            document.getElementById('donorCalAddForm').onsubmit = async (e) => {
                e.preventDefault();
                try {
                    await MediAPI.post('api/donors/availability', {
                        availableDate: document.getElementById('dcDate').value,
                        startTime: document.getElementById('dcStart').value,
                        endTime: document.getElementById('dcEnd').value,
                        status: document.getElementById('dcStatus').value,
                        note: document.getElementById('dcNote').value.trim()
                    });
                    MediAPI.toast('Availability calendar updated!', 'success');
                    this.renderDonorCalendar(user);
                } catch (err) { MediAPI.toast(err.message, 'error'); }
            };
            document.getElementById('donorPrefForm').onsubmit = async (e) => {
                e.preventDefault();
                try {
                    await MediAPI.put('api/donors/preferences', {
                        availabilityStatus: document.getElementById('dpGlobalStatus').value,
                        preferredRequestArea: document.getElementById('dpArea').value.trim(),
                        maxRequestsPerPeriod: parseInt(document.getElementById('dpMax').value, 10),
                        periodDays: parseInt(document.getElementById('dpDays').value, 10),
                        requestNotificationsEnabled: document.getElementById('dpNotifEn').checked,
                        expiryReminderEnabled: document.getElementById('dpExpRem').checked
                    });
                    MediAPI.toast('Privacy & notification frequency settings saved.', 'success');
                    this.renderDonorCalendar(user);
                } catch (err) { MediAPI.toast(err.message, 'error'); }
            };
            document.getElementById('dpWithdrawBtn').onclick = async () => {
                const ok = await MediAPI.confirm('Withdraw Contact Consent', 'Immediately hide your phone/contact info across BloodLink and set consent withdrawn?', 'Withdraw Consent', true);
                if (!ok) return;
                try {
                    await MediAPI.put('api/donors/preferences', { withdrawConsent: true });
                    MediAPI.toast('Contact sharing consent withdrawn.', 'info');
                    this.renderDonorCalendar(user);
                } catch (err) { MediAPI.toast(err.message, 'error'); }
            };
        } catch (err) {
            body.innerHTML = MediAPI.emptyState('Calendar Error', err.message);
        }
    },

    async deleteCalSlot(availabilityId) {
        try {
            await MediAPI.del(`api/donors/availability/${availabilityId}`);
            MediAPI.toast('Availability slot removed.', 'success');
            this.renderDonorCalendar(AppShell.currentUser);
        } catch (err) { MediAPI.toast(err.message, 'error'); }
    },

    async inboxRespond(requestId, decision, consentContact) {
        try {
            await MediAPI.post('api/blood/request-response', { requestId, decision, consentContact });
            MediAPI.toast(`Response recorded (${decision}).`, 'success');
            this.renderDonorCalendar(AppShell.currentUser);
        } catch (err) { MediAPI.toast(err.message, 'error'); }
    },

    openReportAbuseModal(donorId, requestId) {
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <h3>Report Suspicious Activity / Abuse</h3>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <form id="blAbuseForm" style="display:grid;gap:10px;">
                <div><label class="field-label">Reason *</label><textarea id="blAbuseReason" class="input" placeholder="Describe spam, fake emergency, or inappropriate contact..." required></textarea></div>
                <div style="display:flex;justify-content:flex-end;gap:8px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-danger">Submit Moderation Report</button>
                </div>
            </form>
        `);
        document.getElementById('blAbuseForm').onsubmit = async (e) => {
            e.preventDefault();
            try {
                await MediAPI.post('api/blood/report', { targetDonorId: donorId, targetRequestId: requestId, reason: document.getElementById('blAbuseReason').value.trim() });
                MediAPI.closeModal();
                MediAPI.toast('Report submitted for Administrator review.', 'success');
            } catch (err) { MediAPI.toast(err.message, 'error'); }
        };
    }
};
