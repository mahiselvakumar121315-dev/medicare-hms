/**
 * Role-Based Flagship Dashboards: Patient, Doctor, Donor, Admin
 */
window.DashboardModule = {
    greeting() {
        const h = new Date().getHours();
        if (h < 12) return 'Good Morning';
        if (h < 17) return 'Good Afternoon';
        return 'Good Evening';
    },

    async render(container, user) {
        container.innerHTML = MediAPI.loading('Loading ' + user.role + ' Workspace...');
        try {
            const res = await MediAPI.get('api/dashboard');
            const d = res.data;
            let out;
            switch (user.role) {
                case 'PATIENT': out = this.renderPatient(container, user, d); break;
                case 'ADMIN':   out = this.renderAdmin(container, user, d); break;
                case 'DOCTOR':  out = this.renderDoctor(container, user, d); break;
                case 'DONOR':   out = this.renderDonor(container, user, d); break;
                default:
                    container.innerHTML = MediAPI.emptyState('Unsupported Role', 'Contact system administrator.');
                    return;
            }
            if (window.CalendarModule) {
                let calWrap = document.getElementById('dashSmartCalendarMount');
                if (!calWrap) {
                    calWrap = document.createElement('div');
                    calWrap.id = 'dashSmartCalendarMount';
                    calWrap.style.marginTop = '22px';
                    container.appendChild(calWrap);
                }
                CalendarModule.mount(calWrap);
            }
            return out;
        } catch (err) {
            container.innerHTML = `<div class="lux-card">${MediAPI.emptyState('Unable to load dashboard', err.message)}</div>`;
        }
    },

    renderPatient(container, user, d) {
        const p = d.patient || {};
        const todayMeds = d.todayMedicines || [];
        const adherence = d.adherence || { adherencePercentage: 100, takenCount: 0, missedCount: 0, dailyBreakdown: [] };
        const appts = d.upcomingAppointments || [];
        const records = d.recentRecords || [];
        const notifs = d.notifications || [];

        const pct = adherence.adherencePercentage ?? 100;
        const takenToday = todayMeds.filter(m => m.status === 'TAKEN').length;
        const dailyPct = todayMeds.length ? Math.round((takenToday * 100) / todayMeds.length) : 100;
        const lowStockCount = todayMeds.filter(m => m.lowStock).length;
        const totalDoses = (adherence.takenCount || 0) + (adherence.missedCount || 0);

        container.innerHTML = `
            <!-- Top Executive Banner -->
            <section class="exec-banner">
                <div class="exec-banner-content">
                    <div class="exec-eyebrow">
                        <span>HealthCard ID: ${MediAPI.esc(p.healthCardNumber || 'MC-PAT')}</span>
                        <span>&bull;</span>
                        <span>Blood Group: ${MediAPI.esc(p.bloodGroup || 'Not Set')}</span>
                    </div>
                    <h1>${this.greeting()}, ${MediAPI.esc(user.fullName)}</h1>
                    <p>Monitor today's medication schedule, track 7-day adherence analytics, manage upcoming specialist visits, and safeguard your digital records.</p>
                </div>
                <div class="exec-banner-actions">
                    <button class="btn-glass-white" onclick="AppShell.navigate('meditrack');setTimeout(()=>MediTrackModule.openAddMedicineModal(),120);">+ Add Medicine</button>
                    <button class="btn-glass-ghost" onclick="AppShell.navigate('docslot')">Book Doctor</button>
                    <button class="btn-glass-ghost" onclick="AppShell.navigate('healthcard')">Digital HealthCard</button>
                </div>
            </section>

            <!-- 4 Glass KPI Cards -->
            <section class="kpi-grid">
                <div class="kpi-card">
                    <div class="kpi-top">
                        <span class="kpi-label">Today's Medications</span>
                        <div class="kpi-icon icon-blue">
                            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="m10.5 20.5 10-10a4.95 4.95 0 1 0-7-7l-10 10a4.95 4.95 0 1 0 7 7Z"/><path d="m8.5 8.5 7 7"/></svg>
                        </div>
                    </div>
                    <div class="kpi-val-row">
                        <div class="kpi-value">${takenToday} <span style="font-size:1rem;font-weight:600;color:#64748b;">/ ${todayMeds.length}</span></div>
                        <span class="kpi-trend ${lowStockCount > 0 ? 'badge-red' : 'badge-green'}">${lowStockCount > 0 ? `${lowStockCount} Low Stock` : `${dailyPct}% Done`}</span>
                    </div>
                    <div class="kpi-bar-track"><div class="kpi-bar-fill" style="width:${dailyPct}%;"></div></div>
                </div>

                <div class="kpi-card">
                    <div class="kpi-top">
                        <span class="kpi-label">7-Day Adherence</span>
                        <div class="kpi-icon icon-teal">
                            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><polyline points="22 12 18 12 15 21 9 3 6 12 2 12"/></svg>
                        </div>
                    </div>
                    <div class="kpi-val-row">
                        <div class="kpi-value">${pct}%</div>
                        <span class="kpi-trend badge-teal">${adherence.takenCount || 0} Taken &bull; ${adherence.missedCount || 0} Missed</span>
                    </div>
                    <div class="kpi-bar-track"><div class="kpi-bar-fill" style="width:${pct}%;"></div></div>
                </div>

                <div class="kpi-card">
                    <div class="kpi-top">
                        <span class="kpi-label">Upcoming Visits</span>
                        <div class="kpi-icon icon-purple">
                            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="3" y="4" width="18" height="18" rx="3"/><path d="M16 2v4M8 2v4M3 10h18"/></svg>
                        </div>
                    </div>
                    <div class="kpi-val-row">
                        <div class="kpi-value">${appts.length}</div>
                        <span class="kpi-trend badge-purple">${d.totalAppointments || 0} Total Visits</span>
                    </div>
                    <div style="font-size:0.78rem;color:#64748b;">
                        ${appts[0] ? `Next: ${MediAPI.esc(appts[0].doctorName)} (${MediAPI.esc(appts[0].appointmentDate)})` : 'No upcoming consultation'}
                    </div>
                </div>

                <div class="kpi-card">
                    <div class="kpi-top">
                        <span class="kpi-label">HealthCard Readiness</span>
                        <div class="kpi-icon icon-red">
                            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M12 2.69l5.66 5.66a8 8 0 1 1-11.31 0z"/></svg>
                        </div>
                    </div>
                    <div class="kpi-val-row">
                        <div class="kpi-value">${p.profileCompletion || 0}%</div>
                        <span class="kpi-trend badge-red">${MediAPI.esc(p.bloodGroup || 'N/A')} &bull; ${records.length} Files</span>
                    </div>
                    <div class="kpi-bar-track"><div class="kpi-bar-fill" style="width:${p.profileCompletion || 0}%;background:linear-gradient(90deg,#6366f1,#0ea5e9);"></div></div>
                </div>
            </section>

            <!-- Main Analytical Split -->
            <section class="dash-split-main">
                <div class="lux-card">
                    <div class="lux-card-head">
                        <div>
                            <div class="lux-title">Today's Medication Timeline</div>
                            <div class="lux-sub">Live schedule synced from MediTrack &bull; Click to log doses</div>
                        </div>
                        <button class="lux-link-btn" onclick="AppShell.navigate('meditrack')">Open MediTrack &rarr;</button>
                    </div>
                    ${todayMeds.length === 0 ? MediAPI.emptyState('No medicines scheduled today', 'Add a medication in MediTrack to start tracking.') : `
                        <div>
                            ${todayMeds.map(m => `
                                <div class="dose-row">
                                    <div style="display:flex;align-items:center;gap:12px;min-width:0;">
                                        <div class="dose-time-chip">${MediAPI.esc(m.scheduledTime)}</div>
                                        <div style="min-width:0;">
                                            <div style="font-weight:700;font-size:0.9rem;color:#0f172a;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;">
                                                ${MediAPI.esc(m.medicineName)} <span style="font-weight:500;color:#64748b;">(${MediAPI.esc(m.dosage)})</span>
                                            </div>
                                            <div style="font-size:0.76rem;color:#64748b;">
                                                ${MediAPI.esc(m.timeLabel)} &bull; Stock: <strong>${m.stockQuantity}</strong>
                                                ${m.lowStock ? '<span class="badge badge-red" style="margin-left:4px;">Refill Soon</span>' : ''}
                                            </div>
                                        </div>
                                    </div>
                                    <div style="display:flex;align-items:center;gap:6px;flex-shrink:0;">
                                        ${m.status === 'TAKEN'
                                            ? `<span class="dose-action-pill pill-taken">&#10003; Taken</span>`
                                            : `<button class="dose-action-pill pill-pending" onclick="DashboardModule.quickDose(${m.scheduleId}, 'TAKEN')">Mark Taken</button>
                                               ${m.status === 'PENDING' ? `<button class="dose-action-pill pill-missed" onclick="DashboardModule.quickDose(${m.scheduleId}, 'MISSED')">Missed</button>` : ''}`
                                        }
                                    </div>
                                </div>
                            `).join('')}
                        </div>
                    `}
                </div>

                <div class="lux-card">
                    <div class="lux-card-head">
                        <div>
                            <div class="lux-title">Adherence Analytics</div>
                            <div class="lux-sub">7-day dosage consistency &amp; daily trend</div>
                        </div>
                        <button class="lux-link-btn" onclick="MediTrackModule.activeTab='reports';AppShell.navigate('meditrack')">Full Report &rarr;</button>
                    </div>
                    <div style="display:flex;align-items:center;gap:20px;padding:12px 16px;background:#f8fafc;border-radius:16px;margin-bottom:14px;">
                        <div id="patientTopAdhRing"></div>
                        <div style="flex:1;display:grid;gap:7px;font-size:0.84rem;">
                            <div style="display:flex;justify-content:space-between;"><span style="color:#475569;">Doses Taken</span><strong style="color:#059669;">${adherence.takenCount || 0}</strong></div>
                            <div style="display:flex;justify-content:space-between;"><span style="color:#475569;">Doses Missed</span><strong style="color:#e11d48;">${adherence.missedCount || 0}</strong></div>
                            <div style="display:flex;justify-content:space-between;border-top:1px solid #e2e8f0;padding-top:6px;"><span style="color:#475569;">Total Logged</span><strong style="color:#0f172a;">${totalDoses}</strong></div>
                        </div>
                    </div>
                    <div id="patientWeeklyLineChart" style="margin-top:auto;"></div>
                </div>
            </section>

            <!-- Bottom 3-Column Feature Row -->
            <section class="dash-split-3">
                <div class="lux-card">
                    <div class="lux-card-head">
                        <div>
                            <div class="lux-title">Upcoming Appointments &amp; Tokens</div>
                            <div class="lux-sub">Rebook Credits: ${(d.availableCredits || []).length} &bull; Delay Credits: ${(d.delayCompensations || []).length} &bull; Waitlist: ${(d.activeWaitlist || []).length}</div>
                        </div>
                        <button class="lux-link-btn" onclick="DocSlotModule.activeTab='tracker';AppShell.navigate('docslot')">Track Token</button>
                    </div>
                    ${appts.length === 0 ? MediAPI.emptyState('No upcoming visits', 'Book a specialist in DocSlot.') : `
                        <div style="display:flex;flex-direction:column;gap:10px;margin-bottom:12px;">
                            ${appts.slice(0, 3).map(a => `
                                <div style="display:flex;align-items:center;justify-content:space-between;gap:10px;padding:11px 12px;border-radius:14px;background:#f8fafc;border:1px solid #eef2f7;">
                                    <div style="display:flex;align-items:center;gap:10px;">
                                        <div class="avatar-circle" style="background:#0284c7;">${MediAPI.esc(a.tokenCode || ('TKN-' + (a.tokenFormatted || '101')))}</div>
                                        <div>
                                            <div style="font-weight:700;font-size:0.86rem;color:#0f172a;">${MediAPI.esc(a.doctorName)} ${MediAPI.statusBadge(a.doctorLiveStatus || 'AVAILABLE')}</div>
                                            <div style="font-size:0.75rem;color:#64748b;">${MediAPI.esc(a.specialization)} &bull; ${MediAPI.esc(a.appointmentDate)} ${MediAPI.esc(a.timeSlot)} (${MediAPI.esc(a.consultationType || 'IN_PERSON')})</div>
                                        </div>
                                    </div>
                                    <div style="display:flex;gap:4px;">
                                        ${a.consultationType === 'VIDEO' ? `<button class="btn btn-sm btn-primary" onclick="VideoRoomModule.open(${a.appointmentId})">Video</button>` : ''}
                                        <button class="btn btn-sm btn-outline" onclick="DocSlotModule.trackedAppointmentId=${a.appointmentId};DocSlotModule.activeTab='tracker';AppShell.navigate('docslot')">Queue</button>
                                    </div>
                                </div>
                            `).join('')}
                        </div>
                    `}
                    <div style="margin-top:auto;display:flex;gap:8px;flex-wrap:wrap;">
                        <button class="btn btn-sm btn-outline" onclick="DocSlotModule.activeTab='credits';AppShell.navigate('docslot')">My Credits (${(d.availableCredits || []).length})</button>
                        <button class="btn btn-sm btn-outline" onclick="DocSlotModule.activeTab='waitlist';AppShell.navigate('docslot')">Waiting List (${(d.activeWaitlist || []).length})</button>
                        <button class="btn btn-sm btn-outline" onclick="DocSlotModule.activeTab='payments';AppShell.navigate('docslot')">Receipts</button>
                    </div>
                </div>

                <div class="lux-card">
                    <div class="lux-card-head">
                        <div>
                            <div class="lux-title">Quick Module Launcher</div>
                            <div class="lux-sub">Jump directly to any care workflow</div>
                        </div>
                    </div>
                    <div class="launcher-grid">
                        <button class="launcher-tile" onclick="AppShell.navigate('meditrack')">
                            <div class="launcher-ico icon-blue"><svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="m10.5 20.5 10-10a4.95 4.95 0 1 0-7-7l-10 10a4.95 4.95 0 1 0 7 7Z"/></svg></div>
                            <div><div style="font-weight:700;font-size:0.82rem;color:#0f172a;">MediTrack</div><div style="font-size:0.72rem;color:#64748b;">Doses &amp; Refills</div></div>
                        </button>
                        <button class="launcher-tile" onclick="AppShell.navigate('docslot')">
                            <div class="launcher-ico icon-purple"><svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="3" y="4" width="18" height="18" rx="3"/><path d="M16 2v4M8 2v4M3 10h18"/></svg></div>
                            <div><div style="font-weight:700;font-size:0.82rem;color:#0f172a;">DocSlot</div><div style="font-size:0.72rem;color:#64748b;">Book Doctors</div></div>
                        </button>
                        <button class="launcher-tile" onclick="AppShell.navigate('bloodlink')">
                            <div class="launcher-ico icon-red"><svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M12 2.69l5.66 5.66a8 8 0 1 1-11.31 0z"/></svg></div>
                            <div><div style="font-weight:700;font-size:0.82rem;color:#0f172a;">BloodLink</div><div style="font-size:0.72rem;color:#64748b;">Donor Network</div></div>
                        </button>
                        <button class="launcher-tile" onclick="AppShell.navigate('healthcard')">
                            <div class="launcher-ico icon-teal"><svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="2" y="5" width="20" height="14" rx="3"/></svg></div>
                            <div><div style="font-weight:700;font-size:0.82rem;color:#0f172a;">HealthCard</div><div style="font-size:0.72rem;color:#64748b;">Medical Vault</div></div>
                        </button>
                    </div>
                    <div style="margin-top:auto;padding:10px 12px;border-radius:12px;background:#f0fdfa;border:1px solid #ccfbf1;font-size:0.78rem;color:#0f766e;">
                        <strong>Vitals on Record:</strong> ${p.heightCm ? p.heightCm + ' cm' : 'Height N/A'} &bull; ${p.weightKg ? p.weightKg + ' kg' : 'Weight N/A'} &bull; Allergies: ${MediAPI.esc(p.allergies || 'None')}
                    </div>
                </div>

                <div class="lux-card">
                    <div class="lux-card-head">
                        <div>
                            <div class="lux-title">Recent Reports &amp; Alerts</div>
                            <div class="lux-sub">${records.length} documents &bull; ${d.unreadNotifications || 0} unread alerts</div>
                        </div>
                        <button class="lux-link-btn" onclick="AppShell.navigate('healthcard')">HealthCard</button>
                    </div>
                    <div style="display:flex;flex-direction:column;gap:8px;margin-bottom:12px;">
                        ${records.slice(0, 2).map(r => `
                            <div style="display:flex;justify-content:space-between;align-items:center;padding:10px 12px;border-radius:12px;background:#f8fafc;border:1px solid #eef2f7;">
                                <div style="min-width:0;">
                                    <div style="font-weight:700;font-size:0.83rem;color:#0f172a;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;">${MediAPI.esc(r.title)}</div>
                                    <div style="font-size:0.73rem;color:#64748b;">${MediAPI.esc(r.category)} &bull; ${MediAPI.esc(r.recordDate)}</div>
                                </div>
                                <a class="btn btn-sm btn-outline" href="api/healthcard/download/${r.recordId}">Get</a>
                            </div>
                        `).join('') || '<div style="font-size:0.82rem;color:#64748b;">No reports uploaded yet.</div>'}
                    </div>
                    <div style="font-size:0.72rem;font-weight:700;color:#94a3b8;text-transform:uppercase;letter-spacing:0.06em;margin-bottom:6px;">Latest Alerts</div>
                    ${notifs.slice(0, 2).map(n => `
                        <div style="padding:7px 0;border-top:1px solid #f1f5f9;font-size:0.8rem;">
                            <strong style="color:#0f172a;">${MediAPI.esc(n.title)}</strong>
                            <div style="color:#64748b;font-size:0.74rem;">${MediAPI.esc(n.message)}</div>
                        </div>
                    `).join('') || '<div style="font-size:0.8rem;color:#64748b;">All caught up.</div>'}
                </div>
            </section>
        `;

        MediCharts.renderAdherenceRing('patientTopAdhRing', pct, 108, 'Adherence');
        MediCharts.renderWeeklyLine('patientWeeklyLineChart', adherence.dailyBreakdown || []);
    },

    async quickDose(scheduleId, status) {
        try {
            const today = new Date().toISOString().slice(0, 10);
            await MediAPI.post('api/meditrack/log', { scheduleId, status, date: today });
            MediAPI.toast(`Dose marked as ${status}.`, 'success');
            AppShell.refreshNotifications();
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    renderDoctor(container, user, d) {
        const doc = d.doctor || {};
        const todayAppts = d.todayAppointments || [];
        const upcoming = d.upcomingAppointments || [];
        const authPatients = d.authorizedPatients || [];

        container.innerHTML = `
            <section class="exec-banner">
                <div class="exec-banner-content">
                    <div class="exec-eyebrow"><span>${MediAPI.esc(doc.specialization || 'Specialist')}</span><span>&bull;</span><span>${MediAPI.esc(doc.hospitalWing || 'Main Medical Tower')}</span></div>
                    <h1>${MediAPI.esc(user.fullName)}</h1>
                    <p>${MediAPI.esc(doc.qualification || '')} &bull; ${MediAPI.esc(doc.department || '')}. Manage today's patient queue, availability hours, and authorized HealthCards.</p>
                </div>
                <div class="exec-banner-actions">
                    <button class="btn-glass-white" onclick="AppShell.navigate('docslot')">Manage Availability</button>
                    <button class="btn-glass-ghost" onclick="AppShell.navigate('healthcard')">Authorized HealthCards (${authPatients.length})</button>
                </div>
            </section>

            <section class="kpi-grid">
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Today's Consultations</span><div class="kpi-icon icon-blue"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="3" y="4" width="18" height="18" rx="3"/><path d="M16 2v4M8 2v4M3 10h18"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value">${todayAppts.length}</div><span class="kpi-trend badge-blue">Today</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">Scheduled patient visits</div>
                </div>
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Pending Confirmation</span><div class="kpi-icon icon-amber"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><circle cx="12" cy="12" r="10"/><path d="M12 6v6l4 2"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value">${d.pendingAppointments || 0}</div><span class="kpi-trend badge-amber">Action Needed</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">Awaiting slot review</div>
                </div>
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Completed Visits</span><div class="kpi-icon icon-green"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><polyline points="22 4 12 14.01 9 11.01"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value">${d.completedAppointments || 0}</div><span class="kpi-trend badge-green">of ${d.totalAppointments || 0} total</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">Completed consultations</div>
                </div>
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Authorized HealthCards</span><div class="kpi-icon icon-teal"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="2" y="5" width="20" height="14" rx="3"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value">${authPatients.length}</div><span class="kpi-trend ${doc.isAvailable ? 'badge-teal' : 'badge-gray'}">${doc.isAvailable ? 'Accepting' : 'Paused'}</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">Patient-authorized access</div>
                </div>
            </section>

            <section class="dash-split-main">
                <div class="lux-card">
                    <div class="lux-card-head">
                        <div><div class="lux-title">Today's &amp; Upcoming Patient Queue</div><div class="lux-sub">Confirm, complete, or manage appointment status</div></div>
                        <button class="lux-link-btn" onclick="AppShell.navigate('docslot')">Full Queue &rarr;</button>
                    </div>
                    ${upcoming.length === 0 ? MediAPI.emptyState('No upcoming appointments', 'Your schedule is currently clear.') : `
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>Patient</th><th>Date / Slot</th><th>Priority</th><th>Status</th><th>Actions</th></tr></thead>
                            <tbody>
                                ${upcoming.map(a => `
                                    <tr>
                                        <td><strong>${MediAPI.esc(a.patientName)}</strong><br><span style="font-size:0.75rem;color:#64748b;">${MediAPI.esc(a.reason)}</span></td>
                                        <td>${MediAPI.esc(a.appointmentDate)}<br><strong>${MediAPI.esc(a.timeSlot)}</strong><br>${MediAPI.statusBadge(a.consultationType || 'IN_PERSON')}</td>
                                        <td>${MediAPI.statusBadge(a.priority)}</td>
                                        <td>${MediAPI.statusBadge(a.status)}</td>
                                        <td style="white-space:nowrap;">
                                            ${a.consultationType === 'VIDEO' && !['CANCELLED','COMPLETED','NO_SHOW'].includes(a.status) ? `<button class="btn btn-sm btn-primary" onclick="VideoRoomModule.open(${a.appointmentId})">Video Room</button>` : ''}
                                            ${a.status === 'PENDING' ? `<button class="btn btn-sm btn-primary" onclick="DashboardModule.docUpdateAppt(${a.appointmentId}, 'CONFIRMED')">Confirm</button>` : ''}
                                            ${a.status === 'CONFIRMED' && a.consultationType !== 'VIDEO' ? `<button class="btn btn-sm btn-success" onclick="DashboardModule.docUpdateAppt(${a.appointmentId}, 'COMPLETED')">Complete</button>` : ''}
                                            <button class="btn btn-sm btn-outline" onclick="DashboardModule.docUpdateAppt(${a.appointmentId}, 'CANCELLED')">Cancel</button>
                                        </td>
                                    </tr>`).join('')}
                            </tbody></table></div>
                    `}
                </div>

                <div class="lux-card">
                    <div class="lux-card-head">
                        <div><div class="lux-title">Authorized Patient HealthCards</div><div class="lux-sub">Patients who granted you medical record access</div></div>
                        <button class="lux-link-btn" onclick="AppShell.navigate('healthcard')">Open HealthCard</button>
                    </div>
                    ${authPatients.length === 0 ? MediAPI.emptyState('No authorized records yet', 'Patients must explicitly authorize you from their HealthCard.') : `
                        <div style="display:flex;flex-direction:column;gap:10px;">
                            ${authPatients.map(pt => `
                                <div style="display:flex;justify-content:space-between;align-items:center;padding:12px 14px;border:1px solid #e2e8f0;border-radius:14px;background:#f8fafc;">
                                    <div>
                                        <strong>${MediAPI.esc(pt.fullName)}</strong> <span class="badge badge-blue">${MediAPI.esc(pt.bloodGroup || 'N/A')}</span>
                                        <div style="font-size:0.76rem;color:#64748b;">ID: ${MediAPI.esc(pt.healthCardNumber)} &bull; Allergies: ${MediAPI.esc(pt.allergies || 'None')}</div>
                                    </div>
                                    <button class="btn btn-sm btn-primary" onclick="window.__selectedHealthCardPatient=${pt.patientId};AppShell.navigate('healthcard')">View</button>
                                </div>`).join('')}
                        </div>
                    `}
                </div>
            </section>
        `;
    },

    async docUpdateAppt(appointmentId, status) {
        try {
            await MediAPI.put(`api/docslot/appointments/${appointmentId}/status`, { status });
            MediAPI.toast(`Appointment ${status.toLowerCase()}.`, 'success');
            AppShell.refreshNotifications();
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    renderDonor(container, user, d) {
        const donor = d.donor || {};
        const openReqs = d.openRequests || [];
        const emergency = d.emergencyRequests || [];
        const history = d.contributionHistory || [];

        container.innerHTML = `
            <section class="exec-banner" style="background:linear-gradient(125deg, #0b162c 0%, #881337 52%, #0284c7 100%);">
                <div class="exec-banner-content">
                    <div class="exec-eyebrow"><span>Blood Group: ${MediAPI.esc(donor.bloodGroup || 'N/A')}</span><span>&bull;</span><span>City: ${MediAPI.esc(donor.city || 'N/A')}</span></div>
                    <h1>BloodLink Donor Hub &ndash; ${MediAPI.esc(user.fullName)}</h1>
                    <p>Respond to urgent hospital blood requests, manage your donation readiness, and control your contact sharing consent.</p>
                </div>
                <div class="exec-banner-actions">
                    <button class="btn-glass-white" onclick="AppShell.navigate('bloodlink')">Open BloodLink Network</button>
                </div>
            </section>

            <section class="kpi-grid">
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Blood Group</span><div class="kpi-icon icon-red"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M12 2.69l5.66 5.66a8 8 0 1 1-11.31 0z"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value" style="color:#e11d48;">${MediAPI.esc(donor.bloodGroup || 'N/A')}</div><span class="kpi-trend badge-red">${MediAPI.esc(donor.city || '')}</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">Verified donor blood type</div>
                </div>
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Availability</span><div class="kpi-icon icon-teal"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/></svg></div></div>
                    <div class="kpi-val-row"><div style="margin-top:4px;">${MediAPI.statusBadge(donor.availabilityStatus)}</div><span class="kpi-trend badge-blue">${donor.consentContactSharing ? 'Consent On' : 'Private'}</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">Privacy-protected profile</div>
                </div>
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Emergency Requests</span><div class="kpi-icon icon-amber"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value" style="color:#e11d48;">${emergency.length}</div><span class="kpi-trend badge-amber">${openReqs.length} Open</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">Active hospital requests</div>
                </div>
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Verified Donations</span><div class="kpi-icon icon-purple"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M20.84 4.61a5.5 5.5 0 0 0-7.78 0L12 5.67l-1.06-1.06a5.5 5.5 0 0 0-7.78 7.78l1.06 1.06L12 21.23l7.78-7.78 1.06-1.06a5.5 5.5 0 0 0 0-7.78z"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value">${donor.totalDonations || 0}</div><span class="kpi-trend badge-purple">${history.length} Responses</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">Lifetime contribution count</div>
                </div>
            </section>

            <section class="dash-split-main">
                <div class="lux-card">
                    <div class="lux-card-head"><div><div class="lux-title">Active &amp; Emergency Blood Requests</div><div class="lux-sub">Respond with explicit consent to coordinate</div></div><button class="lux-link-btn" onclick="AppShell.navigate('bloodlink')">View All &rarr;</button></div>
                    ${openReqs.length === 0 ? MediAPI.emptyState('No pending blood requests', 'Thank you for keeping your donor status updated.') : `
                        <div style="display:flex;flex-direction:column;gap:10px;">
                            ${openReqs.slice(0, 5).map(r => `
                                <div style="padding:14px;border:1px solid ${r.isEmergency ? '#fecdd3' : '#e2e8f0'};background:${r.isEmergency ? '#fff8f9' : '#f8fafc'};border-radius:14px;">
                                    <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;margin-bottom:6px;">
                                        <div><span class="badge badge-red">${MediAPI.esc(r.bloodGroupNeeded)} &bull; ${r.unitsNeeded} Unit(s)</span> ${r.isEmergency ? '<span class="badge badge-emergency">EMERGENCY</span>' : ''}</div>
                                        ${r.myResponseStatus ? MediAPI.statusBadge(r.myResponseStatus) : `<button class="btn btn-sm btn-primary" onclick="AppShell.navigate('bloodlink')">Respond</button>`}
                                    </div>
                                    <div style="font-weight:700;color:#0f172a;">${MediAPI.esc(r.hospitalName)} (${MediAPI.esc(r.city)})</div>
                                    <div style="font-size:0.78rem;color:#64748b;">Patient: ${MediAPI.esc(r.patientName)} &bull; Needed by: ${MediAPI.esc(r.neededByDate)}</div>
                                </div>`).join('')}
                        </div>
                    `}
                </div>

                <div class="lux-card">
                    <div class="lux-card-head"><div><div class="lux-title">Availability &amp; Consent Settings</div><div class="lux-sub">Control when requesters can see your contact</div></div></div>
                    <form id="donorQuickStatusForm" style="display:flex;flex-direction:column;gap:12px;margin-bottom:18px;padding-bottom:16px;border-bottom:1px solid #e2e8f0;">
                        <div>
                            <label class="field-label">Availability Status</label>
                            <select class="input" id="dqAvail">
                                <option value="AVAILABLE" ${donor.availabilityStatus === 'AVAILABLE' ? 'selected' : ''}>Available to Donate</option>
                                <option value="UNAVAILABLE" ${donor.availabilityStatus === 'UNAVAILABLE' ? 'selected' : ''}>Temporarily Unavailable</option>
                                <option value="RECENTLY_DONATED" ${donor.availabilityStatus === 'RECENTLY_DONATED' ? 'selected' : ''}>Recently Donated (Recovery)</option>
                            </select>
                        </div>
                        <label style="display:flex;align-items:center;gap:8px;font-size:0.84rem;cursor:pointer;color:#334155;">
                            <input type="checkbox" id="dqConsent" ${donor.consentContactSharing ? 'checked' : ''}>
                            <span>Allow verified patients to see my contact phone in BloodLink</span>
                        </label>
                        <button type="submit" class="btn btn-primary">Save Donor Preferences</button>
                    </form>
                    <div style="font-size:0.74rem;font-weight:700;color:#94a3b8;text-transform:uppercase;margin-bottom:8px;">Recent Responses</div>
                    ${history.length === 0 ? '<p style="font-size:0.84rem;color:#64748b;">No responses recorded yet.</p>' : history.slice(0, 4).map(h => `
                        <div style="display:flex;justify-content:space-between;padding:8px 0;border-bottom:1px solid #f1f5f9;font-size:0.84rem;">
                            <div><strong>${MediAPI.esc(h.hospitalName)}</strong> (${MediAPI.esc(h.bloodGroupNeeded)})</div>
                            ${MediAPI.statusBadge(h.responseStatus)}
                        </div>`).join('')}
                </div>
            </section>
        `;
        document.getElementById('donorQuickStatusForm').addEventListener('submit', async (e) => {
            e.preventDefault();
            try {
                await MediAPI.put('api/bloodlink/donor-profile', {
                    availabilityStatus: document.getElementById('dqAvail').value,
                    consentContactSharing: document.getElementById('dqConsent').checked
                });
                MediAPI.toast('Donor availability & privacy consent updated.', 'success');
                this.render(container, user);
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        });
    },

    renderAdmin(container, user, d) {
        container.innerHTML = `
            <section class="exec-banner">
                <div class="exec-banner-content">
                    <div class="exec-eyebrow"><span>System Administrator</span><span>&bull;</span><span>Live MySQL Telemetry</span></div>
                    <h1>Hospital Operations Command Center</h1>
                    <p>Unified operational oversight across registered patients, medical specialists, appointment throughput, and emergency blood requests.</p>
                </div>
                <div class="exec-banner-actions">
                    <button class="btn-glass-white" id="adminAddDocBtn">+ Onboard Doctor</button>
                    <button class="btn-glass-ghost" onclick="ReceptionModule.render(document.getElementById('pageContent'), AppShell.currentUser)">QR Check-In Desk</button>
                    <button class="btn-glass-ghost" onclick="AppShell.navigate('bloodlink')">BloodLink Monitor</button>
                </div>
            </section>

            <section class="kpi-grid">
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Total Patients</span><div class="kpi-icon icon-blue"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value">${d.totalPatients}</div><span class="kpi-trend badge-blue">HealthCards</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">${d.totalMedicalRecords || 0} stored clinical records</div>
                </div>
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Total Doctors</span><div class="kpi-icon icon-teal"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value">${d.totalDoctors}</div><span class="kpi-trend badge-teal">Specialists</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">Active consulting staff</div>
                </div>
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Blood Donors</span><div class="kpi-icon icon-red"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M12 2.69l5.66 5.66a8 8 0 1 1-11.31 0z"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value">${d.totalDonors}</div><span class="kpi-trend badge-red">${d.activeBloodRequests} Active Req</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">${d.emergencyBloodRequests} emergency alerts</div>
                </div>
                <div class="kpi-card">
                    <div class="kpi-top"><span class="kpi-label">Total Appointments</span><div class="kpi-icon icon-purple"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="3" y="4" width="18" height="18" rx="3"/></svg></div></div>
                    <div class="kpi-val-row"><div class="kpi-value">${d.totalAppointments}</div><span class="kpi-trend badge-purple">DocSlot</span></div>
                    <div style="font-size:0.78rem;color:#64748b;">Booked across departments</div>
                </div>
            </section>

            <section class="dash-split-main">
                <div class="lux-card">
                    <div class="lux-card-head"><div><div class="lux-title">Appointment Activity Trend</div><div class="lux-sub">Consultations across recent &amp; upcoming dates</div></div></div>
                    <div id="adminApptChart"></div>
                </div>
                <div class="lux-card">
                    <div class="lux-card-head"><div><div class="lux-title">Blood Supply vs. Active Demand</div><div class="lux-sub">Registered donors vs. active BloodLink requests</div></div></div>
                    <div id="adminBloodChart"></div>
                </div>
            </section>

            <section class="lux-card">
                <div class="lux-card-head">
                    <div><div class="lux-title">Directory &amp; DocSlot Control Center</div><div class="lux-sub">Manage accounts, live doctor status overrides, schedules/breaks/leave &amp; delay compensation</div></div>
                    <div class="pill-tabs" style="margin:0;">
                        <button class="pill-tab active" data-admtab="users">All Accounts</button>
                        <button class="pill-tab" data-admtab="doctors">Doctors &amp; Schedules</button>
                        <button class="pill-tab" data-admtab="compensation">Delay Compensation</button>
                        <button class="pill-tab" data-admtab="videoconfig">Video Settings &amp; Reports</button>
                        <button class="pill-tab" data-admtab="governance">One-ID, Voice &amp; Lang Hub</button>
                        <button class="pill-tab" data-admtab="patients">Patients</button>
                        <button class="pill-tab" data-admtab="donors">Donors</button>
                    </div>
                </div>
                <div id="adminDirectoryBody">${MediAPI.loading('Loading directory...')}</div>
            </section>
        `;

        MediCharts.renderSingleBars('adminApptChart', d.appointmentActivity || [], 'count', 'date', '#0284c7');
        MediCharts.renderGroupedBars('adminBloodChart', d.bloodStats || [], 'donors', 'requests', 'bloodGroup', 'Registered Donors', 'Active Requests', '#0d9488', '#e11d48');

        const loadDir = async (tab) => {
            const box = document.getElementById('adminDirectoryBody');
            box.innerHTML = MediAPI.loading('Fetching ' + tab + '...');
            try {
                if (tab === 'governance') {
                    const [idRes, voiceRes, bloodRes] = await Promise.all([
                        MediAPI.get('api/identity/admin/overview'),
                        MediAPI.get('api/admin/voice-overview'),
                        MediAPI.get('api/admin/blood-overview')
                    ]);
                    const ids = (idRes.data || {}).identities || [];
                    const idAudits = (idRes.data || {}).audits || [];
                    const vCfg = (voiceRes.data || {}).config || {};
                    const vStats = (voiceRes.data || {}).statusStats || {};
                    const bBreakdown = (bloodRes.data || {}).donorStatusBreakdown || {};
                    const bReports = (bloodRes.data || {}).abuseReports || [];
                    const missingKeys = window.MediTranslationLoader ? Array.from(MediTranslationLoader.missingKeys) : [];

                    box.innerHTML = `
                        <div class="grid-2" style="margin-bottom:16px;">
                            <form id="admVoiceForm" style="padding:14px;border-radius:14px;background:#f8fafc;border:1px solid #e2e8f0;display:grid;gap:8px;">
                                <div style="font-weight:700;">Voice Assistant Governance (Zero Audio Stored)</div>
                                <div style="display:flex;gap:10px;align-items:center;">
                                    <label class="field-label" style="margin:0;">Global Voice:</label>
                                    <select id="admVoiceEn" class="input" style="width:140px;"><option value="true" ${vCfg.voiceEnabled !== false ? 'selected' : ''}>Enabled</option><option value="false" ${vCfg.voiceEnabled === false ? 'selected' : ''}>Disabled</option></select>
                                </div>
                                <div><label class="field-label">Approved Intent Categories (CSV)</label><textarea id="admVoiceIntents" class="input" rows="2">${MediAPI.esc((vCfg.allowedIntents || []).join(','))}</textarea></div>
                                <div style="font-size:0.76rem;color:#475569;">Execution Stats: ${Object.entries(vStats).map(([k, v]) => `${k}=${v}`).join(' • ') || 'No commands yet'}</div>
                                <button type="submit" class="btn btn-sm btn-primary">Save Voice Governance</button>
                            </form>

                            <div style="padding:14px;border-radius:14px;background:#f8fafc;border:1px solid #e2e8f0;display:grid;gap:8px;">
                                <div style="font-weight:700;">Multi-Language &amp; Donor Availability Metrics</div>
                                <div style="font-size:0.8rem;">Supported Languages: <strong>English (en), தமிழ் (ta), हिन्दी (hi), తెలుగు (te), മലയാളം (ml)</strong></div>
                                <div style="font-size:0.78rem;color:${missingKeys.length ? '#be123c' : '#059669'};">Missing Translation Keys Monitored: <strong>${missingKeys.length}</strong> ${missingKeys.length ? `(${MediAPI.esc(missingKeys.slice(0, 5).join(', '))})` : '(All keys clean)'}</div>
                                <div style="font-size:0.8rem;">Donor Availability Stats: ${Object.entries(bBreakdown).map(([k, v]) => `<span class="badge badge-blue">${MediAPI.esc(k)}: ${v}</span>`).join(' ') || 'None'}</div>
                            </div>
                        </div>

                        <div style="font-weight:700;margin-bottom:6px;">MediCare One-ID Identities (${ids.length})</div>
                        <div class="table-wrap" style="margin-bottom:16px;"><table class="data-table">
                            <thead><tr><th>One-ID</th><th>Patient</th><th>Status</th><th>Duplicate Flag</th><th>Admin Verification Actions</th></tr></thead>
                            <tbody>${ids.map(it => `
                                <tr>
                                    <td><strong>${MediAPI.esc(it.medicareId)}</strong></td>
                                    <td>${MediAPI.esc(it.fullName)}<br><span style="font-size:0.74rem;color:#64748b;">${MediAPI.esc(it.email)}</span></td>
                                    <td>${MediAPI.statusBadge(it.verificationStatus)}</td>
                                    <td>${it.duplicateReported ? `<span class="badge badge-red">Flagged</span> ${MediAPI.esc(it.duplicateNotes || '')}` : 'Clear'}</td>
                                    <td style="white-space:nowrap;">
                                        <button class="btn btn-sm btn-success" onclick="DashboardModule.adminOneIdAction(${it.patientId}, 'VERIFIED', false)">Verify</button>
                                        <button class="btn btn-sm btn-outline" onclick="DashboardModule.adminOneIdAction(${it.patientId}, '${MediAPI.esc(it.verificationStatus)}', true)">Flag Duplicate</button>
                                        <button class="btn btn-sm btn-danger" onclick="DashboardModule.adminOneIdAction(${it.patientId}, 'SUSPENDED', ${Boolean(it.duplicateReported)})">Suspend</button>
                                    </td>
                                </tr>`).join('')}
                            </tbody>
                        </table></div>

                        <div style="font-weight:700;margin-bottom:6px;">BloodLink Abuse &amp; Fraud Moderation (${bReports.length})</div>
                        <div class="table-wrap" style="margin-bottom:16px;"><table class="data-table">
                            <thead><tr><th>Report</th><th>Reporter</th><th>Target</th><th>Reason</th><th>Status &amp; Moderation</th></tr></thead>
                            <tbody>${bReports.length === 0 ? '<tr><td colspan="5" style="text-align:center;color:#64748b;">No open abuse reports.</td></tr>' : bReports.map(r => `
                                <tr>
                                    <td>#${r.reportId}</td>
                                    <td>${MediAPI.esc(r.reporterName)}</td>
                                    <td>${r.targetRequestId ? `Req #${r.targetRequestId}` : `Donor #${r.targetDonorId}`}</td>
                                    <td style="font-size:0.78rem;">${MediAPI.esc(r.reason)}</td>
                                    <td style="white-space:nowrap;">${MediAPI.statusBadge(r.status)} ${r.status === 'OPEN' ? `<button class="btn btn-sm btn-danger" onclick="DashboardModule.adminModerateBlood(${r.reportId}, 'ACTION_TAKEN', true)">Flag Req</button> <button class="btn btn-sm btn-outline" onclick="DashboardModule.adminModerateBlood(${r.reportId}, 'DISMISSED', false)">Dismiss</button>` : ''}</td>
                                </tr>`).join('')}
                            </tbody>
                        </table></div>

                        <div style="font-weight:700;margin-bottom:6px;">One-ID Access Audit Log (Latest ${idAudits.length})</div>
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>One-ID</th><th>Actor</th><th>Action</th><th>Result</th><th>Details</th></tr></thead>
                            <tbody>${idAudits.slice(0, 20).map(a => `
                                <tr>
                                    <td><code>${MediAPI.esc(a.medicareId || '—')}</code></td>
                                    <td>${MediAPI.esc(a.actorName || 'System')} (${MediAPI.esc(a.actorRole || 'SYS')})</td>
                                    <td><code>${MediAPI.esc(a.action)}</code></td>
                                    <td>${MediAPI.statusBadge(a.accessResult === 'ALLOWED' ? 'CONFIRMED' : 'REJECTED')}</td>
                                    <td style="font-size:0.75rem;">${MediAPI.esc(a.details)}</td>
                                </tr>`).join('')}
                            </tbody>
                        </table></div>`;

                    document.getElementById('admVoiceForm').onsubmit = async (e) => {
                        e.preventDefault();
                        try {
                            await MediAPI.put('api/voice/admin', {
                                voiceEnabled: document.getElementById('admVoiceEn').value === 'true',
                                allowedIntents: document.getElementById('admVoiceIntents').value.trim()
                            });
                            MediAPI.toast('Voice governance updated.', 'success');
                            loadDir('governance');
                        } catch (err) { MediAPI.toast(err.message, 'error'); }
                    };
                    return;
                }
                if (tab === 'videoconfig') {
                    const [vCfgRes, vRepRes] = await Promise.all([
                        MediAPI.get('api/admin/video-config'),
                        MediAPI.get('api/admin/video-reports')
                    ]);
                    const vc = vCfgRes.data || {};
                    const rep = vRepRes.data || {};
                    const bd = rep.statusBreakdown || {};
                    const sessions = rep.recentSessions || [];
                    const audits = rep.auditLogs || [];
                    box.innerHTML = `
                        <form id="admVideoCfgForm" style="padding:16px;border-radius:14px;background:#f8fafc;border:1px solid #e2e8f0;margin-bottom:16px;">
                            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;flex-wrap:wrap;gap:8px;">
                                <div style="font-weight:700;">Global Video Consultation &amp; WebRTC Infrastructure Config</div>
                                <span class="badge ${vc.turnCredentialsConfigured ? 'badge-green' : 'badge-amber'}">TURN Secrets via Env: ${vc.turnCredentialsConfigured ? 'Configured' : 'STUN Only (Set Env for TURN)'}</span>
                            </div>
                            <div class="form-grid">
                                <div><label class="field-label">Video Service</label><select class="input" id="admVidEnabled"><option value="true" ${vc.videoServiceEnabled ? 'selected' : ''}>Enabled</option><option value="false" ${!vc.videoServiceEnabled ? 'selected' : ''}>Disabled</option></select></div>
                                <div><label class="field-label">Require Consent</label><select class="input" id="admVidConsent"><option value="true" ${vc.requirePatientConsent ? 'selected' : ''}>Required</option><option value="false" ${!vc.requirePatientConsent ? 'selected' : ''}>Optional</option></select></div>
                                <div><label class="field-label">Join Window Before (mins)</label><input type="number" class="input" id="admVidBefore" min="0" max="1440" value="${vc.joinWindowBeforeMinutes ?? 15}"></div>
                                <div><label class="field-label">Session Expiry (mins)</label><input type="number" class="input" id="admVidExpiry" min="15" max="1440" value="${vc.sessionExpiryMinutes ?? 90}"></div>
                                <div><label class="field-label">STUN Server URL</label><input type="text" class="input" id="admVidStun" value="${MediAPI.esc(vc.stunServerUrl || 'stun:stun.l.google.com:19302')}"></div>
                                <div><label class="field-label">TURN Relay URL (Optional)</label><input type="text" class="input" id="admVidTurn" placeholder="turn:relay.example.com:3478" value="${MediAPI.esc(vc.turnServerUrl || '')}"></div>
                            </div>
                            <div style="display:flex;justify-content:flex-end;margin-top:10px;"><button type="submit" class="btn btn-sm btn-primary">Save Video Config</button></div>
                        </form>
                        <div style="display:flex;gap:8px;flex-wrap:wrap;margin-bottom:14px;">
                            ${['ROOM_CREATED','WAITING','DOCTOR_JOINED','PATIENT_JOINED','IN_PROGRESS','COMPLETED','CANCELLED','EXPIRED','FAILED'].map(k => `<span class="badge badge-blue">${k}: <strong>${bd[k] || 0}</strong></span>`).join('')}
                        </div>
                        <div style="font-weight:700;margin-bottom:6px;">Recent Video Sessions</div>
                        <div class="table-wrap" style="margin-bottom:16px;"><table class="data-table">
                            <thead><tr><th>Appointment / Room</th><th>Patient</th><th>Doctor</th><th>Schedule</th><th>Status &amp; Consent</th></tr></thead>
                            <tbody>${sessions.length === 0 ? '<tr><td colspan="5" style="text-align:center;color:#64748b;">No video sessions yet.</td></tr>' : sessions.map(s => `
                                <tr>
                                    <td><strong>${MediAPI.esc(s.appointmentCode)}</strong> (${MediAPI.esc(s.tokenCode)})<br><code>${MediAPI.esc(s.meetingReference)}</code></td>
                                    <td>${MediAPI.esc(s.patientName)}</td>
                                    <td>${MediAPI.esc(s.doctorName)}<br><span style="font-size:0.74rem;color:#64748b;">${MediAPI.esc(s.specialization)}</span></td>
                                    <td>${MediAPI.esc(s.appointmentDate)} ${MediAPI.esc(s.timeSlot)}</td>
                                    <td>${MediAPI.statusBadge(s.consultationStatus)} ${s.consentAccepted ? '<span class="badge badge-green">Consent</span>' : ''}${s.failureReason ? `<div style="font-size:0.72rem;color:#be123c;">${MediAPI.esc(s.failureReason)}</div>` : ''}</td>
                                </tr>`).join('')}
                            </tbody>
                        </table></div>
                        <div style="font-weight:700;margin-bottom:6px;">Consultation Security &amp; Audit Trail</div>
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>Appt</th><th>Event</th><th>Actor</th><th>Transition</th><th>Details</th></tr></thead>
                            <tbody>${audits.length === 0 ? '<tr><td colspan="5" style="text-align:center;color:#64748b;">No audit logs yet.</td></tr>' : audits.slice(0, 20).map(a => `
                                <tr>
                                    <td><strong>${MediAPI.esc(a.appointmentCode)}</strong></td>
                                    <td><code>${MediAPI.esc(a.eventType)}</code></td>
                                    <td>${MediAPI.esc(a.actorName || 'SYSTEM')} (${MediAPI.esc(a.actorRole || 'SYS')})</td>
                                    <td>${MediAPI.esc(a.previousStatus || '—')} &rarr; ${MediAPI.esc(a.newStatus || '—')}</td>
                                    <td style="font-size:0.75rem;">${MediAPI.esc(a.details)}</td>
                                </tr>`).join('')}
                            </tbody>
                        </table></div>`;
                    document.getElementById('admVideoCfgForm').onsubmit = async (e) => {
                        e.preventDefault();
                        try {
                            await MediAPI.put('api/admin/video-config', {
                                videoServiceEnabled: document.getElementById('admVidEnabled').value === 'true',
                                requirePatientConsent: document.getElementById('admVidConsent').value === 'true',
                                joinWindowBeforeMinutes: parseInt(document.getElementById('admVidBefore').value, 10),
                                joinWindowAfterMinutes: parseInt(document.getElementById('admVidExpiry').value, 10),
                                sessionExpiryMinutes: parseInt(document.getElementById('admVidExpiry').value, 10),
                                stunServerUrl: document.getElementById('admVidStun').value.trim(),
                                turnServerUrl: document.getElementById('admVidTurn').value.trim()
                            });
                            MediAPI.toast('Video consultation configuration saved.', 'success');
                            loadDir('videoconfig');
                        } catch (err) { MediAPI.toast(err.message, 'error'); }
                    };
                    return;
                }
                if (tab === 'compensation') {
                    const [polRes, listRes] = await Promise.all([
                        MediAPI.get('api/admin/compensation-policy'),
                        MediAPI.get('api/admin/compensations')
                    ]);
                    const pol = polRes.data;
                    const comps = listRes.data || [];
                    box.innerHTML = `
                        <form id="admCompPolicyForm" style="padding:16px;border-radius:14px;background:#f8fafc;border:1px solid #e2e8f0;margin-bottom:16px;">
                            <div style="font-weight:700;margin-bottom:10px;">Smart Queue Delay Compensation Policy (Separate from &#8377;200 Rebooking Credit)</div>
                            <div class="form-grid">
                                <div><label class="field-label">Program Enabled</label>
                                    <select class="input" id="admPolEnabled"><option value="true" ${pol.isEnabled ? 'selected' : ''}>Enabled</option><option value="false" ${!pol.isEnabled ? 'selected' : ''}>Disabled</option></select>
                                </div>
                                <div><label class="field-label">Delay Threshold (Minutes)</label><input type="number" id="admPolThresh" class="input" min="5" max="240" value="${pol.delayThresholdMinutes}"></div>
                                <div><label class="field-label">Service Credit Amount (&#8377;)</label><input type="number" id="admPolAmt" class="input" min="0" max="1000" value="${pol.compensationAmount}"></div>
                                <div><label class="field-label">Max Per Appointment</label><input type="number" id="admPolMax" class="input" min="1" max="1" value="${pol.maxPerAppointment}"></div>
                            </div>
                            <div style="display:flex;justify-content:flex-end;margin-top:10px;">
                                <button type="submit" class="btn btn-sm btn-primary">Save Compensation Policy</button>
                            </div>
                        </form>
                        <div class="table-wrap"><table class="data-table">
                            <thead><tr><th>Code</th><th>Appointment / Patient</th><th>Doctor</th><th>Verified Delay</th><th>Benefit</th><th>Status &amp; Audit Reason</th></tr></thead>
                            <tbody>${comps.length === 0 ? '<tr><td colspan="6" style="text-align:center;color:#64748b;">No compensation evaluations yet.</td></tr>' : comps.map(c => `
                                <tr>
                                    <td><code>${MediAPI.esc(c.compensationCode)}</code></td>
                                    <td><strong>${MediAPI.esc(c.appointmentCode)}</strong> (${MediAPI.esc(c.tokenCode)})<br><span style="font-size:0.75rem;color:#64748b;">${MediAPI.esc(c.patientName)}</span></td>
                                    <td>${MediAPI.esc(c.doctorName)}</td>
                                    <td><strong>${c.verifiedDelayMinutes}m</strong> (Threshold: ${c.thresholdMinutes}m)</td>
                                    <td>&#8377;${c.benefitAmount}</td>
                                    <td>${MediAPI.statusBadge(c.status)}<div style="font-size:0.74rem;color:#475569;margin-top:3px;">${MediAPI.esc(c.decisionReason)}</div></td>
                                </tr>`).join('')}
                            </tbody>
                        </table></div>`;
                    document.getElementById('admCompPolicyForm').onsubmit = async (e) => {
                        e.preventDefault();
                        try {
                            await MediAPI.put('api/admin/compensation-policy', {
                                isEnabled: document.getElementById('admPolEnabled').value === 'true',
                                delayThresholdMinutes: parseInt(document.getElementById('admPolThresh').value, 10),
                                compensationAmount: parseFloat(document.getElementById('admPolAmt').value),
                                compensationType: 'SERVICE_CREDIT',
                                maxPerAppointment: 1
                            });
                            MediAPI.toast('Delay compensation policy saved.', 'success');
                            loadDir('compensation');
                        } catch (err) { MediAPI.toast(err.message, 'error'); }
                    };
                    return;
                }

                const res = await MediAPI.get('api/admin/' + tab);
                const rows = res.data || [];
                if (tab === 'users') {
                    box.innerHTML = `<div class="table-wrap"><table class="data-table">
                        <thead><tr><th>Name</th><th>Username / Email</th><th>Role</th><th>Status</th><th>Action</th></tr></thead>
                        <tbody>${rows.map(u => `
                            <tr>
                                <td><strong>${MediAPI.esc(u.fullName)}</strong></td>
                                <td>@${MediAPI.esc(u.username)}<br><span style="font-size:0.76rem;color:#64748b;">${MediAPI.esc(u.email)}</span></td>
                                <td><span class="badge badge-purple">${MediAPI.esc(u.role)}</span></td>
                                <td>${u.isActive ? '<span class="badge badge-green">ACTIVE</span>' : '<span class="badge badge-red">INACTIVE</span>'}</td>
                                <td>${u.userId === user.userId ? '<span style="font-size:0.76rem;color:#64748b;">Current Admin</span>' :
                                    `<button class="btn btn-sm ${u.isActive ? 'btn-outline' : 'btn-success'}" onclick="DashboardModule.toggleUser(${u.userId}, ${!u.isActive})">${u.isActive ? 'Deactivate' : 'Activate'}</button>`}</td>
                            </tr>`).join('')}
                        </tbody></table></div>`;
                } else if (tab === 'doctors') {
                    box.innerHTML = `<div class="table-wrap"><table class="data-table">
                        <thead><tr><th>Doctor</th><th>Specialization</th><th>Fee</th><th>Video / Clinic</th><th>Live Status</th><th>Actions</th></tr></thead>
                        <tbody>${rows.map(doc => `
                            <tr>
                                <td><strong>${MediAPI.esc(doc.fullName)}</strong><br><span style="font-size:0.76rem;color:#64748b;">${MediAPI.esc(doc.qualification)}</span></td>
                                <td><span class="badge badge-blue">${MediAPI.esc(doc.specialization)}</span></td>
                                <td>&#8377;${doc.consultationFee}</td>
                                <td><button class="btn btn-sm ${doc.supportsVideo ? 'btn-success' : 'btn-outline'}" onclick="DashboardModule.toggleDocVideo(${doc.doctorId}, ${Boolean(doc.supportsInPerson)}, ${!doc.supportsVideo})">${doc.supportsVideo ? 'Video ON' : 'Video OFF'}</button></td>
                                <td>${MediAPI.statusBadge(doc.liveStatus || 'AVAILABLE')}${doc.delayMinutes > 0 ? ` <span style="font-size:0.74rem;color:#c2410c;">+${doc.delayMinutes}m</span>` : ''}</td>
                                <td style="white-space:nowrap;">
                                    <button class="btn btn-sm btn-outline" onclick="DashboardModule.openAdminDocOverride(${doc.doctorId}, '${MediAPI.esc(doc.fullName)}', '${MediAPI.esc(doc.liveStatus || 'AVAILABLE')}')">Override Status</button>
                                    <button class="btn btn-sm btn-outline" onclick="DashboardModule.openAdminScheduleModal(${doc.doctorId}, '${MediAPI.esc(doc.fullName)}')">Schedules / Leave</button>
                                </td>
                            </tr>`).join('')}
                        </tbody></table></div>`;
                } else if (tab === 'patients') {
                    box.innerHTML = `<div class="table-wrap"><table class="data-table">
                        <thead><tr><th>HealthCard ID</th><th>Patient Name</th><th>Blood Group</th><th>City</th><th>Profile Completion</th></tr></thead>
                        <tbody>${rows.map(pt => `
                            <tr>
                                <td><strong>${MediAPI.esc(pt.healthCardNumber)}</strong></td>
                                <td>${MediAPI.esc(pt.fullName)}<br><span style="font-size:0.76rem;color:#64748b;">${MediAPI.esc(pt.email)}</span></td>
                                <td><span class="badge badge-red">${MediAPI.esc(pt.bloodGroup || 'N/A')}</span></td>
                                <td>${MediAPI.esc(pt.city || '—')}</td>
                                <td>${pt.profileCompletion}%</td>
                            </tr>`).join('')}
                        </tbody></table></div>`;
                } else {
                    box.innerHTML = `<div class="table-wrap"><table class="data-table">
                        <thead><tr><th>Donor</th><th>Blood Group</th><th>City</th><th>Donations</th><th>Status</th></tr></thead>
                        <tbody>${rows.map(dn => `
                            <tr>
                                <td><strong>${MediAPI.esc(dn.fullName)}</strong><br><span style="font-size:0.76rem;color:#64748b;">${MediAPI.esc(dn.phone)}</span></td>
                                <td><span class="badge badge-red">${MediAPI.esc(dn.bloodGroup)}</span></td>
                                <td>${MediAPI.esc(dn.city)}</td>
                                <td>${dn.totalDonations}</td>
                                <td>${MediAPI.statusBadge(dn.availabilityStatus)}</td>
                            </tr>`).join('')}
                        </tbody></table></div>`;
                }
            } catch (err) {
                box.innerHTML = MediAPI.emptyState('Error loading directory', err.message);
            }
        };

        loadDir('users');
        container.querySelectorAll('[data-admtab]').forEach(btn => {
            btn.addEventListener('click', () => {
                container.querySelectorAll('[data-admtab]').forEach(b => b.classList.remove('active'));
                btn.classList.add('active');
                loadDir(btn.dataset.admtab);
            });
        });

        document.getElementById('adminAddDocBtn').addEventListener('click', () => this.openAddDoctorModal());
    },

    async toggleUser(userId, active) {
        try {
            await MediAPI.put(`api/admin/users/${userId}/status`, { isActive: active });
            MediAPI.toast('User account status updated.', 'success');
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    async openAdminDocOverride(doctorId, doctorName, currentStatus) {
        let hist = [];
        try { hist = (await MediAPI.get(`api/admin/doctors/${doctorId}/status-history`)).data || []; } catch (_) {}
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <div><h3>Admin Status Override</h3><div style="font-size:0.8rem;color:#64748b;">${MediAPI.esc(doctorName)} &bull; Current: ${MediAPI.esc(currentStatus)}</div></div>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <form id="admOverrideForm" style="display:grid;gap:10px;margin-bottom:14px;">
                <div class="form-grid">
                    <div><label class="field-label">New Live Status</label>
                        <select class="input" id="admOvStatus">
                            ${['AVAILABLE','BUSY','DELAYED','ON_BREAK','ON_LEAVE','OFFLINE'].map(s => `<option value="${s}" ${currentStatus === s ? 'selected' : ''}>${s}</option>`).join('')}
                        </select>
                    </div>
                    <div><label class="field-label">Delay Minutes (if Delayed)</label><input type="number" id="admOvDelay" class="input" min="0" max="240" value="0"></div>
                </div>
                <div><label class="field-label">Audit Override Reason *</label><input type="text" id="admOvNote" class="input" placeholder="e.g., Emergency surgical duty" required></div>
                <div style="display:flex;justify-content:flex-end;gap:8px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-primary">Apply Override &amp; Audit</button>
                </div>
            </form>
            <div style="font-size:0.78rem;font-weight:700;margin-bottom:6px;">Recent Status Audit History</div>
            <div style="max-height:160px;overflow-y:auto;font-size:0.76rem;display:grid;gap:4px;">
                ${hist.length === 0 ? '<span style="color:#64748b;">No history yet.</span>' : hist.map(h => `
                    <div style="padding:6px 8px;background:#f8fafc;border:1px solid #e2e8f0;border-radius:8px;">
                        <strong>${MediAPI.esc(h.previousStatus || 'INIT')} &rarr; ${MediAPI.esc(h.newStatus)}</strong> (${h.isAdminOverride ? 'Admin Override' : 'Doctor'}) &bull; ${MediAPI.esc(h.changedAt)}<br>
                        <span style="color:#475569;">${MediAPI.esc(h.note || '')}</span>
                    </div>`).join('')}
            </div>
        `);
        document.getElementById('admOverrideForm').onsubmit = async (e) => {
            e.preventDefault();
            try {
                await MediAPI.put(`api/admin/doctors/${doctorId}/status-override`, {
                    liveStatus: document.getElementById('admOvStatus').value,
                    delayMinutes: parseInt(document.getElementById('admOvDelay').value || '0', 10),
                    note: document.getElementById('admOvNote').value.trim()
                });
                MediAPI.closeModal();
                MediAPI.toast('Doctor status overridden & audit logged.', 'success');
                this.render(document.getElementById('pageContent'), AppShell.currentUser);
            } catch (err) { MediAPI.toast(err.message, 'error'); }
        };
    },

    async openAdminScheduleModal(doctorId, doctorName) {
        let scheds = [];
        try { scheds = (await MediAPI.get(`api/admin/doctors/${doctorId}/schedule`)).data || []; } catch (_) {}
        const today = new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <div><h3>Manage Schedule, Breaks &amp; Leave</h3><div style="font-size:0.8rem;color:#64748b;">${MediAPI.esc(doctorName)}</div></div>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <form id="admSchedForm" style="display:grid;gap:10px;margin-bottom:14px;">
                <div class="form-grid">
                    <div><label class="field-label">Date *</label><input type="date" id="admSchDate" class="input" min="${today}" value="${today}" required></div>
                    <div><label class="field-label">Schedule Type</label>
                        <select class="input" id="admSchType">
                            <option value="SPECIAL_HOURS">Special Hours / Break</option>
                            <option value="LEAVE">Mark Leave (Block New Bookings)</option>
                            <option value="REGULAR">Regular Hours</option>
                        </select>
                    </div>
                    <div><label class="field-label">Start Time</label><input type="time" id="admSchStart" class="input" value="09:00"></div>
                    <div><label class="field-label">End Time</label><input type="time" id="admSchEnd" class="input" value="17:00"></div>
                    <div><label class="field-label">Break Start</label><input type="time" id="admSchBStart" class="input" value="13:00"></div>
                    <div><label class="field-label">Break End</label><input type="time" id="admSchBEnd" class="input" value="14:00"></div>
                </div>
                <div><label class="field-label">Note (sent to affected patients)</label><input type="text" id="admSchNote" class="input" placeholder="e.g., Afternoon break 1-2 PM or CME leave"></div>
                <div style="display:flex;justify-content:flex-end;gap:8px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-primary">Save Schedule &amp; Notify</button>
                </div>
            </form>
            <div style="font-size:0.78rem;font-weight:700;margin-bottom:6px;">Configured Date Overrides</div>
            <div style="max-height:140px;overflow-y:auto;font-size:0.76rem;display:grid;gap:4px;">
                ${scheds.length === 0 ? '<span style="color:#64748b;">No date overrides configured.</span>' : scheds.map(s => `
                    <div style="padding:6px 8px;background:#f8fafc;border:1px solid #e2e8f0;border-radius:8px;">
                        <strong>${MediAPI.esc(s.scheduleDate)} &bull; ${MediAPI.esc(s.scheduleType)}</strong>
                        ${s.startTime ? ` (${s.startTime}-${s.endTime})` : ''}
                        ${s.breakStart ? ` &bull; Break ${s.breakStart}-${s.breakEnd}` : ''}
                        ${s.note ? `<br><span style="color:#475569;">${MediAPI.esc(s.note)}</span>` : ''}
                    </div>`).join('')}
            </div>
        `);
        document.getElementById('admSchedForm').onsubmit = async (e) => {
            e.preventDefault();
            try {
                await MediAPI.post(`api/admin/doctors/${doctorId}/schedule`, {
                    scheduleDate: document.getElementById('admSchDate').value,
                    scheduleType: document.getElementById('admSchType').value,
                    startTime: document.getElementById('admSchStart').value,
                    endTime: document.getElementById('admSchEnd').value,
                    breakStart: document.getElementById('admSchBStart').value,
                    breakEnd: document.getElementById('admSchBEnd').value,
                    note: document.getElementById('admSchNote').value.trim()
                });
                MediAPI.closeModal();
                MediAPI.toast('Doctor schedule saved & affected patients notified.', 'success');
            } catch (err) { MediAPI.toast(err.message, 'error'); }
        };
    },

    async toggleDocVideo(doctorId, supportsInPerson, supportsVideo) {
        try {
            await MediAPI.put(`api/admin/doctors/${doctorId}/video-support`, { supportsInPerson, supportsVideo });
            MediAPI.toast(`Video consultation capability ${supportsVideo ? 'enabled' : 'disabled'} for doctor.`, 'success');
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) { MediAPI.toast(err.message, 'error'); }
    },

    async adminOneIdAction(patientId, verificationStatus, duplicateReported) {
        const notes = duplicateReported ? 'Flagged for identity duplicate investigation' : ('Status updated by Admin to ' + verificationStatus);
        try {
            await MediAPI.post('api/identity/admin/update', { patientId, verificationStatus, duplicateReported, notes });
            MediAPI.toast('One-ID updated & audited.', 'success');
            const govBtn = document.querySelector('[data-admtab="governance"]');
            if (govBtn) govBtn.click();
        } catch (err) { MediAPI.toast(err.message, 'error'); }
    },

    async adminModerateBlood(reportId, status, flagRequest) {
        try {
            await MediAPI.post('api/admin/blood-moderate', { reportId, status, flagRequest, adminNote: 'Reviewed by Administrator' });
            MediAPI.toast('BloodLink report moderated.', 'success');
            const govBtn = document.querySelector('[data-admtab="governance"]');
            if (govBtn) govBtn.click();
        } catch (err) { MediAPI.toast(err.message, 'error'); }
    },

    openAddDoctorModal() {
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:14px;">
                <h3>Onboard New Doctor</h3>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <form id="addDoctorForm" style="display:flex;flex-direction:column;gap:12px;">
                <div class="form-grid">
                    <div><label class="field-label">Full Name</label><input class="input" name="fullName" placeholder="Dr. Rohan Kulkarni" required></div>
                    <div><label class="field-label">Username</label><input class="input" name="username" placeholder="dr.kulkarni" required></div>
                    <div><label class="field-label">Email</label><input class="input" type="email" name="email" placeholder="kulkarni@medicare.org" required></div>
                    <div><label class="field-label">Phone</label><input class="input" name="phone" placeholder="+1-555-0140" required></div>
                    <div><label class="field-label">Specialization</label><input class="input" name="specialization" placeholder="Neurology" required></div>
                    <div><label class="field-label">Department</label><input class="input" name="department" placeholder="Neurosciences" required></div>
                    <div><label class="field-label">Qualification</label><input class="input" name="qualification" placeholder="MD, DM (Neurology)" required></div>
                    <div><label class="field-label">Experience (Years)</label><input class="input" type="number" name="experienceYears" value="8" min="0" required></div>
                    <div><label class="field-label">Consultation Fee</label><input class="input" type="number" name="consultationFee" value="1000" min="0" required></div>
                    <div><label class="field-label">Temporary Password</label><input class="input" type="password" name="password" value="Doctor@123" required></div>
                </div>
                <div><label class="field-label">Bio</label><textarea class="input" name="bio" placeholder="Clinical focus and credentials"></textarea></div>
                <div style="display:flex;justify-content:flex-end;gap:10px;margin-top:6px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-primary">Create Doctor Account</button>
                </div>
            </form>
        `);
        document.getElementById('addDoctorForm').addEventListener('submit', async (e) => {
            e.preventDefault();
            const fd = new FormData(e.target);
            const payload = Object.fromEntries(fd.entries());
            try {
                await MediAPI.post('api/admin/doctors', payload);
                MediAPI.closeModal();
                MediAPI.toast('Doctor onboarded successfully!', 'success');
                this.render(document.getElementById('pageContent'), AppShell.currentUser);
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        });
    }
};
