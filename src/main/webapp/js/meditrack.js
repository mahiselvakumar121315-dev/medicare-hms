/**
 * Module 1: MediTrack – Smart Medicine Management
 */
window.MediTrackModule = {
    selectedDate: new Date().toISOString().slice(0, 10),
    activeTab: 'timeline',

    async render(container, user) {
        if (user.role !== 'PATIENT') {
            container.innerHTML = `
                <div class="hero-banner">
                    <div>
                        <h1>MediTrack – Smart Medicine Management</h1>
                        <p>Personal medication schedules, adherence analytics, and automated refill reminders for Patient accounts.</p>
                    </div>
                </div>
                <div class="card">
                    ${MediAPI.emptyState('Patient Module View', 'MediTrack manages personal medicine schedules for Patient accounts. Log in as a Patient (e.g., aarav) to test live dosage timelines, stock tracking, and adherence reports.')}
                </div>
            `;
            return;
        }

        container.innerHTML = MediAPI.loading('Loading MediTrack...');
        try {
            const [medsRes, timelineRes, historyRes, reportRes] = await Promise.all([
                MediAPI.get('api/meditrack/medicines'),
                MediAPI.get(`api/meditrack/timeline?date=${this.selectedDate}`),
                MediAPI.get('api/meditrack/history'),
                MediAPI.get('api/meditrack/report?days=7')
            ]);
            const medicines = medsRes.data || [];
            const timeline = timelineRes.data || [];
            const history = historyRes.data || [];
            const report = reportRes.data || {};
            const lowStock = medicines.filter(m => m.lowStock);

            const takenCnt = timeline.filter(t => t.status === 'TAKEN').length;
            const missedCnt = timeline.filter(t => t.status === 'MISSED').length;
            const progressPct = timeline.length ? Math.round((takenCnt * 100) / timeline.length) : 0;

            container.innerHTML = `
                <div class="hero-banner">
                    <div>
                        <h1>MediTrack – Smart Medicine Management</h1>
                        <p>Track daily schedules, monitor stock &amp; refill reminders, prevent duplicate dosages, and visualize weekly/monthly adherence.</p>
                    </div>
                    <div class="hero-banner-actions">
                        <button class="btn btn-white" id="mtAddMedBtn">+ Add Medicine Schedule</button>
                    </div>
                </div>

                ${lowStock.length > 0 ? `
                    <div class="card" style="border-left:5px solid var(--danger-600);background:#fff9fa;padding:16px 20px;">
                        <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:12px;">
                            <div>
                                <strong style="color:var(--danger-700);">Low-Stock Refill Reminder (${lowStock.length} item${lowStock.length > 1 ? 's' : ''})</strong>
                                <div style="font-size:0.86rem;color:var(--text-secondary);">
                                    ${lowStock.map(m => `${MediAPI.esc(m.medicineName)} (${m.stockQuantity} left)`).join(' • ')}
                                </div>
                            </div>
                            <button class="btn btn-sm btn-danger" onclick="MediTrackModule.switchTab('medicines')">Refill Stock</button>
                        </div>
                    </div>
                ` : ''}

                <div class="stats-grid">
                    <div class="stat-card"><div><div class="stat-label">Daily Progress (${this.selectedDate})</div><div class="stat-value">${progressPct}%</div><div class="stat-sub">${takenCnt} of ${timeline.length} doses taken</div></div><div class="stat-icon icon-blue"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><polyline points="22 12 18 12 15 21 9 3 6 12 2 12"/></svg></div></div>
                    <div class="stat-card"><div><div class="stat-label">7-Day Adherence</div><div class="stat-value">${report.adherencePercentage || 0}%</div><div class="stat-sub">${report.takenCount || 0} taken / ${report.missedCount || 0} missed</div></div><div class="stat-icon icon-teal"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><polyline points="22 4 12 14.01 9 11.01"/></svg></div></div>
                    <div class="stat-card"><div><div class="stat-label">Active Prescriptions</div><div class="stat-value">${medicines.length}</div><div class="stat-sub">Saved medicine schedules</div></div><div class="stat-icon icon-purple"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M10.5 20.5 19 12a4.95 4.95 0 1 0-7-7L3.5 13.5a4.95 4.95 0 1 0 7 7Z"/></svg></div></div>
                    <div class="stat-card"><div><div class="stat-label">Missed Today</div><div class="stat-value" style="color:${missedCnt > 0 ? 'var(--danger-600)' : 'inherit'};">${missedCnt}</div><div class="stat-sub">${lowStock.length} low-stock alerts</div></div><div class="stat-icon icon-amber"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><circle cx="12" cy="12" r="10"/><line x1="12" y1="8" x2="12" y2="12"/><line x1="12" y1="16" x2="12.01" y2="16"/></svg></div></div>
                </div>

                <div class="pill-tabs">
                    <button class="pill-tab ${this.activeTab === 'timeline' ? 'active' : ''}" data-mttab="timeline">Smart Daily Timeline</button>
                    <button class="pill-tab ${this.activeTab === 'medicines' ? 'active' : ''}" data-mttab="medicines">My Medicines &amp; Stock</button>
                    <button class="pill-tab ${this.activeTab === 'reports' ? 'active' : ''}" data-mttab="reports">Weekly / Monthly Reports</button>
                    <button class="pill-tab ${this.activeTab === 'history' ? 'active' : ''}" data-mttab="history">Dose History Log</button>
                </div>

                <div id="mtTabBody"></div>
            `;

            document.getElementById('mtAddMedBtn').addEventListener('click', () => this.openAddMedicineModal());
            container.querySelectorAll('[data-mttab]').forEach(btn => {
                btn.addEventListener('click', () => this.switchTab(btn.dataset.mttab));
            });

            this.renderTabBody(medicines, timeline, history, report);
        } catch (err) {
            container.innerHTML = `<div class="card">${MediAPI.emptyState('MediTrack Error', err.message)}</div>`;
        }
    },

    switchTab(tab) {
        this.activeTab = tab;
        this.render(document.getElementById('pageContent'), AppShell.currentUser);
    },

    renderTabBody(medicines, timeline, history, report) {
        const body = document.getElementById('mtTabBody');
        if (this.activeTab === 'timeline') {
            body.innerHTML = `
                <div class="card">
                    <div class="card-header">
                        <div>
                            <div class="card-title">Daily Medicine Timeline</div>
                            <div class="card-subtitle">Color-coded dosage reminders based on your saved schedules</div>
                        </div>
                        <div style="display:flex;align-items:center;gap:8px;">
                            <label class="field-label" style="margin:0;">Date:</label>
                            <input type="date" id="mtDatePick" class="input" style="width:auto;" value="${this.selectedDate}">
                        </div>
                    </div>
                    ${timeline.length === 0 ? MediAPI.emptyState('No doses scheduled for this date', 'Select another date or add a new medicine schedule.') : `
                        <div class="timeline-list">
                            ${timeline.map(t => `
                                <div class="timeline-item status-${t.status}">
                                    <div style="display:flex;align-items:center;gap:14px;">
                                        <div class="timeline-time">
                                            <strong>${MediAPI.esc(t.scheduledTime)}</strong>
                                            <span>${MediAPI.esc(t.timeLabel)}</span>
                                        </div>
                                        <div>
                                            <div style="font-weight:700;font-size:0.96rem;">${MediAPI.esc(t.medicineName)} <span class="badge badge-blue">${MediAPI.esc(t.dosage)}</span> <span class="badge badge-gray">${MediAPI.esc(t.formType)}</span></div>
                                            <div style="font-size:0.8rem;color:var(--text-secondary);margin-top:2px;">
                                                ${MediAPI.esc(t.instructions || 'Follow physician instructions')} • Stock: <strong>${t.stockQuantity}</strong>
                                                ${t.lowStock ? '<span class="badge badge-red">Refill Soon</span>' : ''}
                                            </div>
                                        </div>
                                    </div>
                                    <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;">
                                        ${MediAPI.statusBadge(t.status)}
                                        <button class="btn btn-sm btn-success" onclick="MediTrackModule.logDose(${t.scheduleId}, 'TAKEN')">Mark Taken</button>
                                        <button class="btn btn-sm btn-danger" onclick="MediTrackModule.logDose(${t.scheduleId}, 'MISSED')">Mark Missed</button>
                                    </div>
                                </div>
                            `).join('')}
                        </div>
                    `}
                </div>
            `;
            document.getElementById('mtDatePick').addEventListener('change', (e) => {
                this.selectedDate = e.target.value || new Date().toISOString().slice(0, 10);
                this.render(document.getElementById('pageContent'), AppShell.currentUser);
            });
        } else if (this.activeTab === 'medicines') {
            body.innerHTML = `
                <div class="card">
                    <div class="card-header">
                        <div class="card-title">Saved Medicines &amp; Inventory</div>
                        <button class="btn btn-sm btn-primary" onclick="MediTrackModule.openAddMedicineModal()">+ Add Medicine</button>
                    </div>
                    ${medicines.length === 0 ? MediAPI.emptyState('No medicines added yet', 'Click "+ Add Medicine" to create your schedule.') : `
                        <div class="table-wrap">
                            <table class="data-table">
                                <thead><tr><th>Medicine</th><th>Dosage &amp; Frequency</th><th>Timings</th><th>Stock</th><th>Actions</th></tr></thead>
                                <tbody>
                                    ${medicines.map(m => `
                                        <tr>
                                            <td><strong>${MediAPI.esc(m.medicineName)}</strong><br><span style="font-size:0.76rem;color:var(--text-muted);">${MediAPI.esc(m.instructions || '')}</span></td>
                                            <td>${MediAPI.esc(m.dosage)} (${MediAPI.esc(m.formType)})<br><span style="font-size:0.76rem;color:var(--text-muted);">${MediAPI.esc(m.frequency)}</span></td>
                                            <td>${(m.schedules || []).map(s => `<span class="badge badge-blue" style="margin:2px;">${MediAPI.esc(s.scheduledTime)} (${MediAPI.esc(s.startDate)} to ${MediAPI.esc(s.endDate)})</span>`).join('') || '—'}</td>
                                            <td><strong>${m.stockQuantity}</strong> ${m.lowStock ? '<br><span class="badge badge-red">Low Stock</span>' : '<br><span class="badge badge-green">In Stock</span>'}</td>
                                            <td style="white-space:nowrap;">
                                                <button class="btn btn-sm btn-outline" onclick="MediTrackModule.restock(${m.medicineId}, '${MediAPI.esc(m.medicineName)}')">+ Refill</button>
                                                <button class="btn btn-sm btn-danger" onclick="MediTrackModule.deleteMed(${m.medicineId}, '${MediAPI.esc(m.medicineName)}')">Delete</button>
                                            </td>
                                        </tr>
                                    `).join('')}
                                </tbody>
                            </table>
                        </div>
                    `}
                </div>
            `;
        } else if (this.activeTab === 'reports') {
            body.innerHTML = `
                <div class="card">
                    <div class="card-header">
                        <div>
                            <div class="card-title">Adherence Analytics Report</div>
                            <div class="card-subtitle">Compare weekly (7-day) and monthly (30-day) medicine compliance</div>
                        </div>
                        <div style="display:flex;gap:8px;">
                            <button class="btn btn-sm btn-outline" id="rep7Btn">Last 7 Days</button>
                            <button class="btn btn-sm btn-primary" id="rep30Btn">Last 30 Days</button>
                        </div>
                    </div>
                    <div class="grid-2" style="margin-bottom:0;">
                        <div>
                            <h4 style="margin-bottom:10px;">Compliance Score</h4>
                            <div id="mtReportDonut"></div>
                        </div>
                        <div>
                            <h4 style="margin-bottom:10px;">Daily Taken vs. Missed Doses</h4>
                            <div id="mtReportBars"></div>
                        </div>
                    </div>
                </div>
            `;
            const drawReport = (rep) => {
                MediCharts.renderDonut('mtReportDonut', rep.adherencePercentage, `${rep.days}-Day Rate`, '#0284c7');
                MediCharts.renderGroupedBars('mtReportBars', rep.dailyBreakdown || [], 'taken', 'missed', 'date', 'Taken', 'Missed', '#10b981', '#e11d48');
            };
            drawReport(report);
            document.getElementById('rep7Btn').onclick = async () => {
                const r = await MediAPI.get('api/meditrack/report?days=7');
                drawReport(r.data);
            };
            document.getElementById('rep30Btn').onclick = async () => {
                const r = await MediAPI.get('api/meditrack/report?days=30');
                drawReport(r.data);
            };
        } else {
            body.innerHTML = `
                <div class="card">
                    <div class="card-header"><div class="card-title">Medicine Dose History</div></div>
                    ${history.length === 0 ? MediAPI.emptyState('No logged doses yet', 'Your Taken and Missed dose records will appear here.') : `
                        <div class="table-wrap">
                            <table class="data-table">
                                <thead><tr><th>Date</th><th>Medicine</th><th>Scheduled</th><th>Status</th><th>Notes</th></tr></thead>
                                <tbody>
                                    ${history.map(h => `
                                        <tr>
                                            <td>${MediAPI.esc(h.logDate)}</td>
                                            <td><strong>${MediAPI.esc(h.medicineName)}</strong> (${MediAPI.esc(h.dosage)})</td>
                                            <td>${MediAPI.esc(h.scheduledTime)} • ${MediAPI.esc(h.timeLabel)}</td>
                                            <td>${MediAPI.statusBadge(h.status)}</td>
                                            <td>${MediAPI.esc(h.notes || '—')}</td>
                                        </tr>
                                    `).join('')}
                                </tbody>
                            </table>
                        </div>
                    `}
                </div>
            `;
        }
    },

    async logDose(scheduleId, status) {
        try {
            await MediAPI.post('api/meditrack/log', { scheduleId, status, date: this.selectedDate });
            MediAPI.toast(`Dose marked as ${status}.`, 'success');
            AppShell.refreshNotifications();
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    async restock(medicineId, name) {
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <h3>Refill Stock: ${MediAPI.esc(name)}</h3>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <form id="restockForm" style="display:flex;flex-direction:column;gap:12px;">
                <div><label class="field-label">Units to Add</label><input type="number" class="input" id="restockUnits" value="30" min="1" max="1000" required></div>
                <div style="display:flex;justify-content:flex-end;gap:10px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-primary">Confirm Refill</button>
                </div>
            </form>
        `);
        document.getElementById('restockForm').onsubmit = async (e) => {
            e.preventDefault();
            try {
                await MediAPI.post('api/meditrack/restock', {
                    medicineId,
                    addUnits: parseInt(document.getElementById('restockUnits').value, 10)
                });
                MediAPI.closeModal();
                MediAPI.toast('Stock replenished!', 'success');
                this.render(document.getElementById('pageContent'), AppShell.currentUser);
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };
    },

    async deleteMed(medicineId, name) {
        const ok = await MediAPI.confirm(
            'Delete Medicine Schedule',
            `Are you sure you want to permanently remove "${name}" and its scheduled reminders?`,
            'Delete Medicine',
            true
        );
        if (!ok) return;
        try {
            await MediAPI.del(`api/meditrack/medicines/${medicineId}`);
            MediAPI.toast('Medicine schedule deleted.', 'success');
            this.render(document.getElementById('pageContent'), AppShell.currentUser);
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    },

    openAddMedicineModal() {
        const today = new Date().toISOString().slice(0, 10);
        const nextMonth = new Date(Date.now() + 30 * 86400000).toISOString().slice(0, 10);
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:14px;">
                <h3>Add Medicine &amp; Schedule</h3>
                <button class="modal-close" onclick="MediAPI.closeModal()">&times;</button>
            </div>
            <form id="addMedicineForm" style="display:flex;flex-direction:column;gap:12px;">
                <div class="form-grid">
                    <div><label class="field-label">Medicine Name *</label><input class="input" name="medicineName" placeholder="e.g., Amoxicillin" required></div>
                    <div><label class="field-label">Dosage * (e.g., 500 mg)</label><input class="input" name="dosage" placeholder="500 mg" required></div>
                    <div>
                        <label class="field-label">Form</label>
                        <select class="input" name="formType">
                            <option value="Tablet">Tablet</option><option value="Capsule">Capsule</option>
                            <option value="Syrup">Syrup</option><option value="Inhaler">Inhaler</option>
                            <option value="Drops">Drops</option><option value="Injection">Injection</option>
                        </select>
                    </div>
                    <div>
                        <label class="field-label">Frequency *</label>
                        <select class="input" name="frequency">
                            <option value="Once Daily">Once Daily</option>
                            <option value="Twice Daily">Twice Daily</option>
                            <option value="Three Times Daily">Three Times Daily</option>
                            <option value="As Scheduled">As Scheduled</option>
                        </select>
                    </div>
                    <div><label class="field-label">Start Date *</label><input class="input" type="date" name="startDate" value="${today}" required></div>
                    <div><label class="field-label">End Date *</label><input class="input" type="date" name="endDate" value="${nextMonth}" required></div>
                    <div><label class="field-label">Stock Quantity</label><input class="input" type="number" name="stockQuantity" value="30" min="0" required></div>
                    <div><label class="field-label">Low-Stock Refill Alert At</label><input class="input" type="number" name="refillThreshold" value="5" min="0" required></div>
                </div>
                <div>
                    <label class="field-label">Reminder Timings * (comma-separated 24h HH:mm, e.g. 08:00, 20:00)</label>
                    <input class="input" name="timingsText" value="08:00, 20:00" required>
                </div>
                <div>
                    <label class="field-label">Instructions</label>
                    <input class="input" name="instructions" placeholder="Take after meals with water">
                </div>
                <div style="display:flex;justify-content:flex-end;gap:10px;margin-top:6px;">
                    <button type="button" class="btn btn-outline" onclick="MediAPI.closeModal()">Cancel</button>
                    <button type="submit" class="btn btn-primary">Save Medicine Schedule</button>
                </div>
            </form>
        `);
        document.getElementById('addMedicineForm').onsubmit = async (e) => {
            e.preventDefault();
            const fd = new FormData(e.target);
            const raw = Object.fromEntries(fd.entries());
            if (raw.endDate < raw.startDate) {
                MediAPI.toast('End date cannot be earlier than start date.', 'error');
                return;
            }
            const timings = raw.timingsText.split(',').map(s => s.trim()).filter(Boolean);
            try {
                await MediAPI.post('api/meditrack/medicines', {
                    ...raw,
                    stockQuantity: parseInt(raw.stockQuantity, 10),
                    refillThreshold: parseInt(raw.refillThreshold, 10),
                    timings
                });
                MediAPI.closeModal();
                MediAPI.toast('Medicine & reminder schedule saved!', 'success');
                AppShell.refreshNotifications();
                this.render(document.getElementById('pageContent'), AppShell.currentUser);
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };
    }
};
