/**
 * Module 4: HealthCard – Digital Patient Health Records & Access Control
 */
window.HealthCardModule = {
    activeTab: 'card',

    async render(container, user) {
        if (user.role === 'DOCTOR') {
            return this.renderDoctorAuthorizedView(container, user);
        }
        if (user.role !== 'PATIENT') {
            container.innerHTML = `
                <div class="hero-banner">
                    <div>
                        <h1>HealthCard – Digital Patient Health Records</h1>
                        <p>Protected clinical document vault and longitudinal health timeline.</p>
                    </div>
                </div>
                <div class="card">
                    ${MediAPI.emptyState('Confidential Records Protected', 'Patient HealthCards are strictly accessible only to the owning Patient and Doctors explicitly authorized by that Patient.')}
                </div>
            `;
            return;
        }

        container.innerHTML = MediAPI.loading('Loading Digital HealthCard...');
        try {
            const [profRes, recRes, timeRes, authRes] = await Promise.all([
                MediAPI.get('api/healthcard/profile'),
                MediAPI.get('api/healthcard/records'),
                MediAPI.get('api/healthcard/timeline'),
                MediAPI.get('api/healthcard/authorizations')
            ]);
            const p = profRes.data || {};
            const records = recRes.data || [];
            const timeline = timeRes.data || [];
            const authDocs = authRes.data || [];

            container.innerHTML = `
                <div class="hero-banner">
                    <div>
                        <h1>HealthCard – Digital Patient Health Records</h1>
                        <p>Your portable medical ID, encrypted document vault, integrated appointment &amp; medication timeline, and doctor access permissions.</p>
                    </div>
                    <div class="hero-banner-actions">
                        <button class="btn btn-white" id="hcDownloadSummaryBtn">Download Health Summary</button>
                        <button class="btn btn-white" id="hcUploadBtn">+ Upload Medical Report</button>
                    </div>
                </div>

                <div class="grid-2" style="align-items:stretch;">
                    <div class="digital-health-card">
                        <div style="display:flex;justify-content:space-between;align-items:flex-start;margin-bottom:18px;">
                            <div>
                                <div style="font-size:0.75rem;text-transform:uppercase;letter-spacing:0.1em;opacity:0.8;">MediCare Digital HealthCard</div>
                                <h2 style="font-size:1.5rem;font-weight:800;margin-top:2px;">${MediAPI.esc(p.fullName)}</h2>
                                <div style="font-size:0.86rem;opacity:0.88;">ID: <strong>${MediAPI.esc(p.healthCardNumber)}</strong></div>
                            </div>
                            <span style="padding:8px 14px;border-radius:14px;background:rgba(225,29,72,0.92);font-weight:800;font-size:1.15rem;">
                                ${MediAPI.esc(p.bloodGroup || 'N/A')}
                            </span>
                        </div>
                        <div style="display:grid;grid-template-columns:repeat(2,1fr);gap:10px;font-size:0.82rem;margin-bottom:16px;">
                            <div><span style="opacity:0.75;">DOB:</span> <strong>${MediAPI.esc(p.dateOfBirth || 'Not set')}</strong></div>
                            <div><span style="opacity:0.75;">Gender:</span> <strong>${MediAPI.esc(p.gender || 'Not set')}</strong></div>
                            <div><span style="opacity:0.75;">Allergies:</span> <strong>${MediAPI.esc(p.allergies || 'None recorded')}</strong></div>
                            <div><span style="opacity:0.75;">Conditions:</span> <strong>${MediAPI.esc(p.chronicConditions || 'None recorded')}</strong></div>
                            <div><span style="opacity:0.75;">Emergency:</span> <strong>${MediAPI.esc(p.emergencyContactName || '—')} (${MediAPI.esc(p.emergencyContactPhone || '—')})</strong></div>
                            <div><span style="opacity:0.75;">Vitals:</span> <strong>${p.heightCm ? p.heightCm + ' cm' : '—'} / ${p.weightKg ? p.weightKg + ' kg' : '—'}</strong></div>
                        </div>
                        <div style="font-size:0.74rem;opacity:0.8;">Archival patient health summary • Strictly protected by role-based access control</div>
                    </div>

                    <div class="card" style="margin-bottom:0;display:flex;flex-direction:column;justify-content:space-between;">
                        <div>
                            <div class="card-header" style="margin-bottom:10px;">
                                <div>
                                    <div class="card-title">Profile Completion</div>
                                    <div class="card-subtitle">Keep emergency &amp; allergy fields complete</div>
                                </div>
                                <strong style="font-size:1.4rem;color:var(--primary-600);">${p.profileCompletion || 0}%</strong>
                            </div>
                            <div class="progress-track" style="margin-bottom:18px;">
                                <div class="progress-fill" style="width:${p.profileCompletion || 0}%;"></div>
                            </div>
                            <div style="display:grid;grid-template-columns:1fr 1fr;gap:12px;">
                                <div style="padding:12px;background:var(--bg-subtle);border-radius:12px;">
                                    <div style="font-size:0.76rem;color:var(--text-muted);">Uploaded Reports</div>
                                    <strong style="font-size:1.35rem;">${records.length}</strong>
                                </div>
                                <div style="padding:12px;background:var(--bg-subtle);border-radius:12px;">
                                    <div style="font-size:0.76rem;color:var(--text-muted);">Authorized Doctors</div>
                                    <strong style="font-size:1.35rem;">${authDocs.filter(d => d.isAuthorized).length}</strong>
                                </div>
                            </div>
                        </div>
                        <div style="margin-top:16px;font-size:0.78rem;color:var(--text-muted);">
                            Note: HealthCard stores uploaded medical documents and history only; it does not generate medical diagnoses.
                        </div>
                    </div>
                </div>

                <div class="pill-tabs" style="margin-top:20px;">
                    <button class="pill-tab ${this.activeTab === 'card' ? 'active' : ''}" data-hctab="card">Medical Reports (${records.length})</button>
                    <button class="pill-tab ${this.activeTab === 'oneid' ? 'active' : ''}" data-hctab="oneid">MediCare One-ID &amp; Privacy</button>
                    <button class="pill-tab ${this.activeTab === 'timeline' ? 'active' : ''}" data-hctab="timeline">Medical Timeline (${timeline.length})</button>
                    <button class="pill-tab ${this.activeTab === 'edit' ? 'active' : ''}" data-hctab="edit">Update Health Profile</button>
                    <button class="pill-tab ${this.activeTab === 'auth' ? 'active' : ''}" data-hctab="auth">Doctor Access Permissions</button>
                </div>

                <div id="hcBody"></div>
            `;

            document.getElementById('hcUploadBtn').onclick = () => this.openUploadModal();
            document.getElementById('hcDownloadSummaryBtn').onclick = () => this.downloadSummary(p.patientId);
            container.querySelectorAll('[data-hctab]').forEach(btn => {
                btn.onclick = () => {
                    this.activeTab = btn.dataset.hctab;
                    this.render(container, user);
                };
            });

            if (this.activeTab === 'oneid') {
                this.renderOneIdPrivacyTab(p);
            } else {
                this.renderPatientTab(p, records, timeline, authDocs);
            }
        } catch (err) {
            container.innerHTML = `<div class="card">${MediAPI.emptyState('HealthCard Error', err.message)}</div>`;
        }
    },

    renderPatientTab(p, records, timeline, authDocs) {
        const body = document.getElementById('hcBody');
        if (this.activeTab === 'card') {
            body.innerHTML = `
                <div class="card">
                    <div class="card-header">
                        <div>
                            <div class="card-title">Uploaded Medical Reports &amp; Documents</div>
                            <div class="card-subtitle">Allowed types: PDF, PNG, JPG, TXT, CSV (max 5 MB)</div>
                        </div>
                        <button class="btn btn-sm btn-primary" onclick="HealthCardModule.openUploadModal()">+ Upload Report</button>
                    </div>
                    ${records.length === 0 ? MediAPI.emptyState('No medical reports uploaded', 'Upload lab results, imaging, or discharge summaries for safe storage.') : `
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>Title &amp; Notes</th><th>Category</th><th>Report Date</th><th>Lab / Hospital</th><th>File</th><th>Actions</th></tr></thead>
                            <tbody>
                                ${records.map(r => `
                                    <tr>
                                        <td><strong>${MediAPI.esc(r.title)}</strong><br><span style="font-size:0.76rem;color:var(--text-muted);">${MediAPI.esc(r.notes || '')}</span></td>
                                        <td><span class="badge badge-purple">${MediAPI.esc(r.category.replace(/_/g, ' '))}</span></td>
                                        <td>${MediAPI.esc(r.recordDate)}</td>
                                        <td>${MediAPI.esc(r.hospitalOrLab || '—')}</td>
                                        <td style="font-size:0.78rem;">${MediAPI.esc(r.fileName)}<br><span style="color:var(--text-muted);">${Math.max(1, Math.round(r.fileSizeBytes / 1024))} KB</span></td>
                                        <td style="white-space:nowrap;">
                                            <a class="btn btn-sm btn-outline" href="api/healthcard/download/${r.recordId}">Download</a>
                                            <button class="btn btn-sm btn-danger" onclick="HealthCardModule.deleteRecord(${r.recordId}, '${MediAPI.esc(r.title)}')">Delete</button>
                                        </td>
                                    </tr>
                                `).join('')}
                            </tbody>
                        </table></div>
                    `}
                </div>
            `;
        } else if (this.activeTab === 'timeline') {
            body.innerHTML = `
                <div class="card">
                    <div class="card-header"><div class="card-title">Integrated Health Timeline</div><div class="card-subtitle">Unified view of Medical Reports, DocSlot Appointments, and MediTrack Prescriptions</div></div>
                    ${timeline.length === 0 ? MediAPI.emptyState('Timeline is empty', 'Events appear automatically across modules.') : `
                        <div class="timeline-list">
                            ${timeline.map(ev => `
                                <div class="timeline-item" style="border-left-color:${ev.eventType === 'RECORD' ? '#7c3aed' : ev.eventType === 'APPOINTMENT' ? '#0284c7' : '#0d9488'};">
                                    <div>
                                        <span class="badge ${ev.eventType === 'RECORD' ? 'badge-purple' : ev.eventType === 'APPOINTMENT' ? 'badge-blue' : 'badge-teal'}">${MediAPI.esc(ev.eventType)}</span>
                                        <strong style="margin-left:8px;">${MediAPI.esc(ev.title)}</strong>
                                        <div style="font-size:0.8rem;color:var(--text-muted);margin-top:3px;">${MediAPI.esc(ev.subtitle)}</div>
                                        ${ev.details ? `<div style="font-size:0.82rem;color:var(--text-secondary);margin-top:4px;">${MediAPI.esc(ev.details)}</div>` : ''}
                                    </div>
                                    <div style="font-weight:700;font-size:0.84rem;white-space:nowrap;">${MediAPI.esc(ev.eventDate)}</div>
                                </div>
                            `).join('')}
                        </div>
                    `}
                </div>
            `;
        } else if (this.activeTab === 'edit') {
            body.innerHTML = `
                <div class="card">
                    <div class="card-header"><div class="card-title">Update Patient Health Profile</div></div>
                    <form id="hcProfileForm" style="display:flex;flex-direction:column;gap:14px;">
                        <div class="form-grid">
                            <div><label class="field-label">Date of Birth</label><input class="input" type="date" name="dateOfBirth" value="${MediAPI.esc(p.dateOfBirth || '')}"></div>
                            <div>
                                <label class="field-label">Gender</label>
                                <select class="input" name="gender">
                                    ${['Male','Female','Other','Prefer not to say'].map(g => `<option value="${g}" ${p.gender === g ? 'selected' : ''}>${g}</option>`).join('')}
                                </select>
                            </div>
                            <div>
                                <label class="field-label">Blood Group</label>
                                <select class="input" name="bloodGroup">
                                    <option value="">Not Set</option>
                                    ${['O+','O-','A+','A-','B+','B-','AB+','AB-'].map(bg => `<option value="${bg}" ${p.bloodGroup === bg ? 'selected' : ''}>${bg}</option>`).join('')}
                                </select>
                            </div>
                            <div><label class="field-label">City</label><input class="input" name="city" value="${MediAPI.esc(p.city || '')}"></div>
                            <div><label class="field-label">Height (cm)</label><input class="input" type="number" step="0.1" name="heightCm" value="${p.heightCm || ''}"></div>
                            <div><label class="field-label">Weight (kg)</label><input class="input" type="number" step="0.1" name="weightKg" value="${p.weightKg || ''}"></div>
                            <div><label class="field-label">Emergency Contact Name</label><input class="input" name="emergencyContactName" value="${MediAPI.esc(p.emergencyContactName || '')}"></div>
                            <div><label class="field-label">Emergency Contact Phone</label><input class="input" name="emergencyContactPhone" value="${MediAPI.esc(p.emergencyContactPhone || '')}"></div>
                        </div>
                        <div><label class="field-label">Address</label><input class="input" name="address" value="${MediAPI.esc(p.address || '')}"></div>
                        <div><label class="field-label">Known Allergies</label><textarea class="input" name="allergies">${MediAPI.esc(p.allergies || '')}</textarea></div>
                        <div><label class="field-label">Chronic Conditions / Medical History</label><textarea class="input" name="chronicConditions">${MediAPI.esc(p.chronicConditions || '')}</textarea></div>
                        <div><button type="submit" class="btn btn-primary">Save HealthCard Profile</button></div>
                    </form>
                </div>
            `;
            document.getElementById('hcProfileForm').onsubmit = async (e) => {
                e.preventDefault();
                const payload = Object.fromEntries(new FormData(e.target).entries());
                try {
                    await MediAPI.put('api/healthcard/profile', payload);
                    MediAPI.toast('HealthCard profile updated.', 'success');
                    this.render(document.getElementById('pageContent'), AppShell.currentUser);
                } catch (err) {
                    MediAPI.toast(err.message, 'error');
                }
            };
        } else {
            body.innerHTML = `
                <div class="card">
                    <div class="card-header">
                        <div>
                            <div class="card-title">Doctor Record Access Authorization</div>
                            <div class="card-subtitle">Doctors can only view or download your HealthCard if you explicitly authorize them below</div>
                        </div>
                    </div>
                    <div class="table-wrap"><table class="data-table">
                        <thead><tr><th>Doctor</th><th>Specialization</th><th>Department</th><th>Access Status</th><th>Toggle</th></tr></thead>
                        <tbody>
                            ${authDocs.map(d => `
                                <tr>
                                    <td><strong>${MediAPI.esc(d.doctorName)}</strong></td>
                                    <td><span class="badge badge-blue">${MediAPI.esc(d.specialization)}</span></td>
                                    <td>${MediAPI.esc(d.department)}</td>
                                    <td>${d.isAuthorized ? '<span class="badge badge-green">AUTHORIZED</span>' : '<span class="badge badge-gray">RESTRICTED</span>'}</td>
                                    <td>
                                        <button class="btn btn-sm ${d.isAuthorized ? 'btn-danger' : 'btn-success'}" onclick="HealthCardModule.toggleDoctorAuth(${d.doctorId}, ${!d.isAuthorized})">
                                            ${d.isAuthorized ? 'Revoke Access' : 'Grant Access'}
                                        </button>
                                    </td>
                                </tr>
                            `).join('')}
                        </tbody>
                    </table></div>
                </div>
            `;
        }
    },

    async toggleDoctorAuth(doctorId, isAuthorized) {
        try {
            await MediAPI.put('api/healthcard/authorizations', { doctorId, isAuthorized });
            MediAPI.toast(isAuthorized ? 'Doctor authorized to view HealthCard.' : 'Doctor access revoked.', 'success');
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    openUploadModal() {
        const today = new Date().toISOString().slice(0, 10);
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <h3>Upload Medical Report</h3>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <form id="hcUploadForm" style="display:flex;flex-direction:column;gap:12px;">
                <div><label class="field-label">Report Title *</label><input class="input" name="title" placeholder="e.g., Complete Blood Count Report" required></div>
                <div class="form-grid">
                    <div>
                        <label class="field-label">Category *</label>
                        <select class="input" name="category">
                            <option value="LAB_REPORT">Lab Report</option>
                            <option value="PRESCRIPTION">Prescription</option>
                            <option value="IMAGING">Imaging / Scan / ECG</option>
                            <option value="DISCHARGE_SUMMARY">Discharge Summary</option>
                            <option value="VACCINATION">Vaccination Record</option>
                            <option value="OTHER">Other</option>
                        </select>
                    </div>
                    <div><label class="field-label">Report Date *</label><input class="input" type="date" name="recordDate" value="${today}" required></div>
                </div>
                <div><label class="field-label">Hospital or Lab Name</label><input class="input" name="hospitalOrLab" placeholder="MediCare Diagnostics Lab"></div>
                <div><label class="field-label">Notes</label><textarea class="input" name="notes" placeholder="Optional archival context"></textarea></div>
                <div>
                    <label class="field-label">Attach Document * (PDF, PNG, JPG, TXT, CSV • Max 5 MB)</label>
                    <input class="input" type="file" name="file" accept=".pdf,.png,.jpg,.jpeg,.txt,.csv" required>
                </div>
                <div style="display:flex;justify-content:flex-end;gap:10px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-primary">Upload to HealthCard</button>
                </div>
            </form>
        `);
        document.getElementById('hcUploadForm').onsubmit = async (e) => {
            e.preventDefault();
            const fd = new FormData(e.target);
            const file = fd.get('file');
            if (!file || file.size === 0) {
                MediAPI.toast('Please choose a file.', 'error');
                return;
            }
            if (file.size > 5 * 1024 * 1024) {
                MediAPI.toast('File exceeds 5 MB maximum size.', 'error');
                return;
            }
            try {
                await MediAPI.post('api/healthcard/records', fd);
                MediAPI.closeModal();
                MediAPI.toast('Medical report uploaded!', 'success');
                AppShell.refreshNotifications();
                this.render(document.getElementById('pageContent'), AppShell.currentUser);
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };
    },

    async deleteRecord(recordId, title) {
        const ok = await MediAPI.confirm('Delete Medical Report', `Permanently delete "${title}" from your HealthCard?`, 'Delete Report', true);
        if (!ok) return;
        try {
            await MediAPI.del(`api/healthcard/records/${recordId}`);
            MediAPI.toast('Medical record deleted.', 'success');
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    async downloadSummary(patientId = null) {
        try {
            const url = patientId ? `api/healthcard/summary?patientId=${patientId}` : 'api/healthcard/summary';
            const res = await MediAPI.get(url);
            const s = res.data;
            const p = s.patient || {};
            const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>HealthCard Summary - ${MediAPI.esc(p.fullName)}</title>
                <style>body{font-family:Arial,sans-serif;padding:32px;color:#0f172a;max-width:900px;margin:auto}h1{color:#0369a1}table{width:100%;border-collapse:collapse;margin:12px 0}th,td{border:1px solid #cbd5e1;padding:8px;text-align:left;font-size:13px}th{background:#f1f5f9}.note{padding:12px;background:#fffbeb;border:1px solid #fde68a;border-radius:8px;margin-top:16px;font-size:12px}</style></head><body>
                <h1>MediCare Digital HealthCard Summary</h1>
                <p><strong>Patient:</strong> ${MediAPI.esc(p.fullName)} (${MediAPI.esc(p.healthCardNumber)}) | <strong>Blood Group:</strong> ${MediAPI.esc(p.bloodGroup || 'N/A')} | <strong>Generated:</strong> ${MediAPI.esc(s.generatedAt)}</p>
                <p><strong>Allergies:</strong> ${MediAPI.esc(p.allergies || 'None')} | <strong>Conditions:</strong> ${MediAPI.esc(p.chronicConditions || 'None')}</p>
                <h3>Medical Records (${(s.records || []).length})</h3>
                <table><tr><th>Date</th><th>Title</th><th>Category</th><th>Lab/Hospital</th></tr>
                ${(s.records || []).map(r => `<tr><td>${MediAPI.esc(r.recordDate)}</td><td>${MediAPI.esc(r.title)}</td><td>${MediAPI.esc(r.category)}</td><td>${MediAPI.esc(r.hospitalOrLab || '')}</td></tr>`).join('')}
                </table>
                <h3>Appointments (${(s.appointments || []).length})</h3>
                <table><tr><th>Date</th><th>Doctor</th><th>Specialization</th><th>Status</th></tr>
                ${(s.appointments || []).map(a => `<tr><td>${MediAPI.esc(a.appointmentDate)} ${MediAPI.esc(a.timeSlot)}</td><td>${MediAPI.esc(a.doctorName)}</td><td>${MediAPI.esc(a.specialization)}</td><td>${MediAPI.esc(a.status)}</td></tr>`).join('')}
                </table>
                <h3>Current Medicines (${(s.medicines || []).length})</h3>
                <table><tr><th>Medicine</th><th>Dosage</th><th>Frequency</th></tr>
                ${(s.medicines || []).map(m => `<tr><td>${MediAPI.esc(m.medicineName)}</td><td>${MediAPI.esc(m.dosage)}</td><td>${MediAPI.esc(m.frequency)}</td></tr>`).join('')}
                </table>
                <div class="note">${MediAPI.esc(s.disclaimer)}</div></body></html>`;
            const blob = new Blob([html], { type: 'text/html' });
            const a = document.createElement('a');
            a.href = URL.createObjectURL(blob);
            a.download = `HealthCard_Summary_${p.healthCardNumber || 'Patient'}.html`;
            a.click();
            URL.revokeObjectURL(a.href);
            MediAPI.toast('HealthCard summary downloaded.', 'success');
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    async renderDoctorAuthorizedView(container, user) {
        container.innerHTML = MediAPI.loading('Loading authorized patient records...');
        try {
            const authRes = await MediAPI.get('api/healthcard/authorized-patients');
            const patients = authRes.data || [];
            if (patients.length === 0) {
                container.innerHTML = `
                    <div class="hero-banner"><div><h1>HealthCard – Authorized Patient Records</h1><p>Doctors can access patient medical records only with explicit patient authorization.</p></div></div>
                    <div class="card">${MediAPI.emptyState('No Authorized Patients', 'Ask your patients to grant you access from their HealthCard Permissions tab.')}</div>
                `;
                return;
            }
            const selectedId = window.__selectedHealthCardPatient || patients[0].patientId;
            const [profRes, recRes, timeRes] = await Promise.all([
                MediAPI.get(`api/healthcard/profile?patientId=${selectedId}`),
                MediAPI.get(`api/healthcard/records?patientId=${selectedId}`),
                MediAPI.get(`api/healthcard/timeline?patientId=${selectedId}`)
            ]);
            const p = profRes.data;
            const records = recRes.data || [];
            const timeline = timeRes.data || [];

            container.innerHTML = `
                <div class="hero-banner">
                    <div>
                        <h1>Authorized Patient HealthCard</h1>
                        <p>Viewing records explicitly shared with ${MediAPI.esc(user.fullName)}</p>
                    </div>
                    <div class="hero-banner-actions">
                        <select id="docSelectPatient" class="input" style="min-width:240px;">
                            ${patients.map(pt => `<option value="${pt.patientId}" ${pt.patientId == selectedId ? 'selected' : ''}>${MediAPI.esc(pt.fullName)} (${MediAPI.esc(pt.healthCardNumber)})</option>`).join('')}
                        </select>
                        <button class="btn btn-white" onclick="HealthCardModule.downloadSummary(${p.patientId})">Download Summary</button>
                    </div>
                </div>
                <div class="card">
                    <div class="card-header">
                        <div>
                            <div class="card-title">${MediAPI.esc(p.fullName)} <span class="badge badge-red">${MediAPI.esc(p.bloodGroup || 'N/A')}</span></div>
                            <div class="card-subtitle">Allergies: ${MediAPI.esc(p.allergies || 'None')} • Chronic Conditions: ${MediAPI.esc(p.chronicConditions || 'None')}</div>
                        </div>
                    </div>
                    ${records.length === 0 ? MediAPI.emptyState('No uploaded documents', '') : `
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>Title</th><th>Category</th><th>Date</th><th>Hospital/Lab</th><th>Download</th></tr></thead>
                            <tbody>${records.map(r => `
                                <tr>
                                    <td><strong>${MediAPI.esc(r.title)}</strong></td>
                                    <td><span class="badge badge-purple">${MediAPI.esc(r.category)}</span></td>
                                    <td>${MediAPI.esc(r.recordDate)}</td>
                                    <td>${MediAPI.esc(r.hospitalOrLab || '—')}</td>
                                    <td><a class="btn btn-sm btn-primary" href="api/healthcard/download/${r.recordId}">Download</a></td>
                                </tr>`).join('')}
                            </tbody></table></div>
                    `}
                </div>
                <div class="card">
                    <div class="card-header"><div class="card-title">Patient Clinical Timeline (${timeline.length})</div></div>
                    <div class="timeline-list">
                        ${timeline.slice(0, 10).map(ev => `
                            <div class="timeline-item">
                                <div><span class="badge badge-blue">${MediAPI.esc(ev.eventType)}</span> <strong style="margin-left:6px;">${MediAPI.esc(ev.title)}</strong><div style="font-size:0.8rem;color:var(--text-muted);">${MediAPI.esc(ev.subtitle)}</div></div>
                                <strong>${MediAPI.esc(ev.eventDate)}</strong>
                            </div>
                        `).join('')}
                    </div>
                </div>
            `;
            document.getElementById('docSelectPatient').onchange = (e) => {
                window.__selectedHealthCardPatient = parseInt(e.target.value, 10);
                this.render(container, user);
            };
        } catch (err) {
            container.innerHTML = `<div class="card">${MediAPI.emptyState('Authorization Required', err.message)}</div>`;
        }
    },

    async renderOneIdPrivacyTab(p) {
        const body = document.getElementById('hcBody');
        body.innerHTML = MediAPI.loading('Loading MediCare One-ID & Access Audit Trail...');
        try {
            const idRes = await MediAPI.get('api/identity/me');
            const idData = idRes.data || {};
            const qrTokens = idData.qrTokens || [];
            const audits = idData.accessAudits || [];
            body.innerHTML = `
                <div class="grid-2" style="align-items:stretch;">
                    <div class="card" style="background:linear-gradient(135deg,#0b162c,#0d3b66);color:#fff;">
                        <div style="display:flex;justify-content:space-between;align-items:flex-start;margin-bottom:14px;">
                            <div>
                                <div style="font-size:0.72rem;text-transform:uppercase;letter-spacing:0.1em;color:#bae6fd;">MediCare One-ID Digital Card</div>
                                <h3 style="color:#fff;margin:4px 0 2px;font-size:1.3rem;">${MediAPI.esc(idData.fullName || p.fullName)}</h3>
                                <div style="font-size:1.05rem;font-weight:800;letter-spacing:0.06em;color:#38bdf8;">${MediAPI.esc(idData.medicareId)}</div>
                            </div>
                            ${MediAPI.statusBadge(idData.verificationStatus || 'PENDING')}
                        </div>
                        <div style="font-size:0.8rem;color:#e0f2fe;display:grid;gap:4px;margin-bottom:14px;">
                            <div>Connected Modules: <strong>MediTrack &bull; DocSlot &bull; BloodLink &bull; HealthCard &bull; EmergencyConnect</strong></div>
                            <div>Verified Contact: <strong>${MediAPI.esc(idData.maskedPhone)}</strong> &bull; <strong>${MediAPI.esc(idData.maskedEmail)}</strong></div>
                            <div>QR Safety: Contains revocable hash reference only (zero medical history, OTP, or session ID).</div>
                        </div>
                        <div style="display:flex;gap:8px;flex-wrap:wrap;">
                            <button type="button" class="btn btn-sm btn-primary" id="oneIdIssueQrBtn">Generate Revocable QR Token</button>
                            <button type="button" class="btn btn-sm btn-danger" id="oneIdRevokeAllBtn">Revoke All Active QRs</button>
                        </div>
                    </div>

                    <div class="card">
                        <div class="card-header"><div class="card-title">Contact Verification (Hashed OTP) &amp; Temporary QR Preview</div></div>
                        <div id="oneIdQrPreviewBox" style="margin-bottom:12px;"></div>
                        <form id="oneIdOtpForm" style="display:grid;gap:8px;">
                            <div style="display:flex;gap:8px;flex-wrap:wrap;">
                                <select id="oneIdOtpType" class="input" style="width:120px;"><option value="PHONE">Phone</option><option value="EMAIL">Email</option></select>
                                <input type="text" id="oneIdOtpContact" class="input" style="flex:1;" placeholder="Enter registered phone or email" value="${MediAPI.esc(p.phone || '')}" required>
                                <button type="button" class="btn btn-sm btn-outline" id="oneIdSendOtpBtn">Send OTP</button>
                            </div>
                            <div style="display:flex;gap:8px;">
                                <input type="text" id="oneIdOtpCode" class="input" maxlength="6" placeholder="6-digit OTP">
                                <button type="submit" class="btn btn-sm btn-success">Verify Identity</button>
                            </div>
                        </form>
                    </div>
                </div>

                <div class="card">
                    <div class="card-header"><div class="card-title">Temporary QR Access Tokens (${qrTokens.length})</div><div class="card-subtitle">Revoke any active token immediately to block scanning</div></div>
                    ${qrTokens.length === 0 ? MediAPI.emptyState('No QR tokens generated yet', 'Click Generate Revocable QR Token to create a temporary pass.') : `
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>ID</th><th>Purpose</th><th>Status</th><th>Expires At</th><th>Action</th></tr></thead>
                            <tbody>${qrTokens.map(q => `
                                <tr>
                                    <td>#QR-${q.qrId}</td>
                                    <td>${MediAPI.esc(q.purpose)}</td>
                                    <td>${MediAPI.statusBadge(q.status)}</td>
                                    <td>${MediAPI.esc(q.expiresAt)}</td>
                                    <td>${q.status === 'ACTIVE' ? `<button class="btn btn-sm btn-danger" onclick="HealthCardModule.revokeOneIdQr(${q.qrId})">Revoke</button>` : MediAPI.esc(q.revokedAt || 'Closed')}</td>
                                </tr>`).join('')}
                            </tbody>
                        </table></div>
                    `}
                </div>

                <div class="card">
                    <div class="card-header"><div class="card-title">One-ID Security &amp; Access Audit Log (${audits.length})</div></div>
                    ${audits.length === 0 ? MediAPI.emptyState('No access events logged yet', '') : `
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>Action</th><th>Actor</th><th>Result</th><th>Details</th><th>Time</th></tr></thead>
                            <tbody>${audits.map(a => `
                                <tr>
                                    <td><code>${MediAPI.esc(a.action)}</code></td>
                                    <td>${MediAPI.esc(a.actorName || 'System')} (${MediAPI.esc(a.actorRole || 'SYS')})</td>
                                    <td>${MediAPI.statusBadge(a.accessResult === 'ALLOWED' ? 'CONFIRMED' : 'REJECTED')}</td>
                                    <td style="font-size:0.78rem;">${MediAPI.esc(a.details)}</td>
                                    <td style="font-size:0.74rem;white-space:nowrap;">${MediAPI.esc(a.createdAt)}</td>
                                </tr>`).join('')}
                            </tbody>
                        </table></div>
                    `}
                </div>
            `;

            document.getElementById('oneIdIssueQrBtn').onclick = async () => {
                try {
                    const res = await MediAPI.post('api/identity/qr', { purpose: 'CLINICAL_IDENTITY', validMinutes: 60 });
                    const d = res.data;
                    const box = document.getElementById('oneIdQrPreviewBox');
                    const svg = window.MediQR ? MediQR.toSvg(d.qrToken, 148) : '';
                    box.innerHTML = `<div class="qr-box-card">${svg}<div style="font-size:0.75rem;word-break:break-all;"><code>${MediAPI.esc(d.qrToken)}</code></div><div style="font-size:0.72rem;color:#64748b;">Valid until ${MediAPI.esc(d.expiresAt)}</div></div>`;
                    MediAPI.toast('Temporary revocable QR token generated.', 'success');
                } catch (err) { MediAPI.toast(err.message, 'error'); }
            };
            document.getElementById('oneIdRevokeAllBtn').onclick = async () => {
                await this.revokeOneIdQr(null);
            };
            document.getElementById('oneIdSendOtpBtn').onclick = async () => {
                try {
                    const r = await MediAPI.post('api/identity/verify/send-otp', {
                        contactType: document.getElementById('oneIdOtpType').value,
                        contact: document.getElementById('oneIdOtpContact').value.trim()
                    });
                    MediAPI.toast(r.message || 'OTP sent!', 'success');
                } catch (err) { MediAPI.toast(err.message, 'error'); }
            };
            document.getElementById('oneIdOtpForm').onsubmit = async (e) => {
                e.preventDefault();
                try {
                    await MediAPI.post('api/identity/verify/confirm-otp', {
                        contactType: document.getElementById('oneIdOtpType').value,
                        contact: document.getElementById('oneIdOtpContact').value.trim(),
                        otp: document.getElementById('oneIdOtpCode').value.trim()
                    });
                    MediAPI.toast('Identity contact verified!', 'success');
                    this.renderOneIdPrivacyTab(p);
                } catch (err) { MediAPI.toast(err.message, 'error'); }
            };
        } catch (err) {
            body.innerHTML = MediAPI.emptyState('One-ID Error', err.message);
        }
    },

    async revokeOneIdQr(qrId) {
        try {
            await MediAPI.post('api/identity/qr/revoke', qrId ? { qrId } : {});
            MediAPI.toast('QR token(s) revoked immediately.', 'success');
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) { MediAPI.toast(err.message, 'error'); }
    }
};
