/**
 * Feature Three (v6): Smart Interactive Dashboard Calendar
 * Supports Monthly Grid, Weekly Strip, Day Agenda Drawer, Category Filtering,
 * and deep-links to DocSlot, MediTrack, BloodLink, and Video Rooms.
 */
window.CalendarModule = {
    viewMode: 'MONTH', // MONTH | WEEK | DAY
    filterCategory: 'ALL', // ALL | APPOINTMENT | MEDICINE | DONOR | SCHEDULE
    currentYear: new Date().getFullYear(),
    currentMonth: new Date().getMonth(), // 0-indexed
    selectedDate: null,
    events: [],
    todayDate: null,

    async renderStandalone(container) {
        container.innerHTML = `
            <div class="hero-banner">
                <div>
                    <h1>Smart Interactive Healthcare Calendar</h1>
                    <p>Unified schedule for doctor consultations, MediTrack medication timings, donor availability, and clinic updates.</p>
                </div>
                <div class="hero-banner-actions">
                    <button class="btn btn-white" onclick="AppShell.navigate('docslot')">+ Book Appointment</button>
                </div>
            </div>
            <div id="calendarWidgetMount"></div>
        `;
        await this.mount(document.getElementById('calendarWidgetMount'));
    },

    async mount(targetEl) {
        if (!targetEl) return;
        this.targetEl = targetEl;
        targetEl.innerHTML = MediAPI.loading('Loading Interactive Calendar...');
        try {
            const { startStr, endStr } = this.computeRange();
            const res = await MediAPI.get(`api/calendar/events?start=${encodeURIComponent(startStr)}&end=${encodeURIComponent(endStr)}`);
            const d = res.data || {};
            this.events = d.events || [];
            this.todayDate = d.todayDate || new Date().toISOString().slice(0, 10);
            if (!this.selectedDate || this.selectedDate < startStr || this.selectedDate > endStr) {
                this.selectedDate = (this.todayDate >= startStr && this.todayDate <= endStr) ? this.todayDate : startStr;
            }
            this.draw();
        } catch (err) {
            targetEl.innerHTML = `<div class="lux-card">${MediAPI.emptyState('Calendar Unavailable', err.message)}</div>`;
        }
    },

    computeRange() {
        const y = this.currentYear;
        const m = this.currentMonth;
        const first = new Date(y, m, 1);
        const last = new Date(y, m + 1, 0);
        const fmt = (dt) => `${dt.getFullYear()}-${String(dt.getMonth() + 1).padStart(2, '0')}-${String(dt.getDate()).padStart(2, '0')}`;
        return { startStr: fmt(first), endStr: fmt(last), daysInMonth: last.getDate(), startDow: first.getDay() };
    },

    filteredEvents() {
        if (this.filterCategory === 'ALL') return this.events;
        return this.events.filter(e => e.category === this.filterCategory);
    },

    draw() {
        const el = this.targetEl;
        if (!el) return;
        const { daysInMonth, startDow } = this.computeRange();
        const monthName = new Date(this.currentYear, this.currentMonth, 1).toLocaleString('en-US', { month: 'long', year: 'numeric' });
        const evList = this.filteredEvents();

        const byDay = {};
        evList.forEach(e => {
            byDay[e.eventDate] = byDay[e.eventDate] || [];
            byDay[e.eventDate].push(e);
        });

        const dayEvents = byDay[this.selectedDate] || [];

        let mainCalendarHtml = '';
        if (this.viewMode === 'MONTH') {
            const cells = [];
            for (let i = 0; i < startDow; i++) cells.push('<div class="mc-cal-day muted"></div>');
            for (let day = 1; day <= daysInMonth; day++) {
                const ds = `${this.currentYear}-${String(this.currentMonth + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
                const list = byDay[ds] || [];
                const isToday = ds === this.todayDate;
                const isSel = ds === this.selectedDate;
                cells.push(`
                    <button type="button" class="mc-cal-day ${isToday ? 'today' : ''} ${isSel ? 'selected' : ''}" onclick="CalendarModule.selectDate('${ds}')">
                        <div style="display:flex;justify-content:space-between;align-items:center;width:100%;">
                            <span class="mc-cal-num">${day}</span>
                            ${list.length ? `<span style="font-size:0.65rem;color:var(--text-muted);font-weight:700;">${list.length}</span>` : ''}
                        </div>
                        <div class="mc-cal-dots">
                            ${list.slice(0, 2).map(x => `<span class="mc-cal-pill ${MediAPI.esc(x.colorKey || 'blue')}">${MediAPI.esc(x.timeLabel || '')} ${MediAPI.esc(x.title)}</span>`).join('')}
                            ${list.length > 2 ? `<span style="font-size:0.64rem;color:var(--text-muted);">+${list.length - 2} more</span>` : ''}
                        </div>
                    </button>
                `);
            }
            mainCalendarHtml = `
                <div class="mc-cal-grid">
                    <div class="mc-cal-head">Sun</div><div class="mc-cal-head">Mon</div><div class="mc-cal-head">Tue</div>
                    <div class="mc-cal-head">Wed</div><div class="mc-cal-head">Thu</div><div class="mc-cal-head">Fri</div><div class="mc-cal-head">Sat</div>
                    ${cells.join('')}
                </div>
            `;
        } else if (this.viewMode === 'WEEK') {
            const sel = new Date(this.selectedDate + 'T00:00:00');
            const weekStart = new Date(sel);
            weekStart.setDate(sel.getDate() - sel.getDay());
            const weekCols = [];
            for (let i = 0; i < 7; i++) {
                const dObj = new Date(weekStart);
                dObj.setDate(weekStart.getDate() + i);
                const ds = `${dObj.getFullYear()}-${String(dObj.getMonth() + 1).padStart(2, '0')}-${String(dObj.getDate()).padStart(2, '0')}`;
                const list = byDay[ds] || [];
                weekCols.push(`
                    <div class="mc-cal-day ${ds === this.todayDate ? 'today' : ''} ${ds === this.selectedDate ? 'selected' : ''}" style="min-height:155px;" onclick="CalendarModule.selectDate('${ds}')">
                        <div class="mc-cal-num">${dObj.toLocaleDateString('en-US', { weekday: 'short', day: 'numeric' })}</div>
                        <div style="display:flex;flex-direction:column;gap:4px;">
                            ${list.length ? list.map(x => `<span class="mc-cal-pill ${MediAPI.esc(x.colorKey || 'blue')}">${MediAPI.esc(x.timeLabel)} &bull; ${MediAPI.esc(x.title)}</span>`).join('')
                                : '<span style="font-size:0.7rem;color:var(--text-muted);">Open</span>'}
                        </div>
                    </div>
                `);
            }
            mainCalendarHtml = `<div class="mc-cal-grid">${weekCols.join('')}</div>`;
        } else {
            mainCalendarHtml = dayEvents.length
                ? `<div style="display:flex;flex-direction:column;gap:8px;">
                    ${dayEvents.map(x => this.renderEventRow(x)).join('')}
                   </div>`
                : MediAPI.emptyState('No events scheduled', `Clear schedule for ${this.selectedDate}.`);
        }

        el.innerHTML = `
            <div class="lux-card">
                <div class="lux-card-head" style="flex-wrap:wrap;gap:10px;">
                    <div>
                        <div class="lux-card-title">Smart Interactive Calendar &ndash; ${MediAPI.esc(monthName)}</div>
                        <div class="lux-card-sub">Click any date to inspect agenda, appointments, medicines, or donor availability.</div>
                    </div>
                    <div style="display:flex;gap:6px;flex-wrap:wrap;align-items:center;">
                        <button class="btn btn-sm btn-outline" onclick="CalendarModule.stepMonth(-1)">&larr;</button>
                        <button class="btn btn-sm btn-outline" onclick="CalendarModule.goToday()">Today</button>
                        <button class="btn btn-sm btn-outline" onclick="CalendarModule.stepMonth(1)">&rarr;</button>
                        <button class="btn btn-sm ${this.viewMode === 'MONTH' ? 'btn-primary' : 'btn-outline'}" onclick="CalendarModule.setView('MONTH')">Month</button>
                        <button class="btn btn-sm ${this.viewMode === 'WEEK' ? 'btn-primary' : 'btn-outline'}" onclick="CalendarModule.setView('WEEK')">Week</button>
                        <button class="btn btn-sm ${this.viewMode === 'DAY' ? 'btn-primary' : 'btn-outline'}" onclick="CalendarModule.setView('DAY')">Day</button>
                    </div>
                </div>

                <div style="display:flex;gap:6px;flex-wrap:wrap;margin-bottom:12px;">
                    ${['ALL', 'APPOINTMENT', 'MEDICINE', 'DONOR', 'SCHEDULE'].map(cat => `
                        <button type="button" class="btn btn-sm ${this.filterCategory === cat ? 'btn-primary' : 'btn-outline'}" onclick="CalendarModule.setFilter('${cat}')">
                            ${cat === 'ALL' ? 'All Events' : cat.charAt(0) + cat.slice(1).toLowerCase()}
                        </button>
                    `).join('')}
                </div>

                <div class="dash-split-main" style="grid-template-columns:1.45fr 0.75fr;gap:16px;">
                    <div>${mainCalendarHtml}</div>
                    <div style="border:1px solid var(--border-light);border-radius:14px;padding:14px;background:var(--bg-subtle);">
                        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;">
                            <strong style="font-size:0.9rem;">Agenda: ${MediAPI.esc(this.selectedDate)}</strong>
                            <span class="badge badge-blue">${dayEvents.length} item(s)</span>
                        </div>
                        <div style="display:flex;flex-direction:column;gap:8px;max-height:360px;overflow-y:auto;">
                            ${dayEvents.length
                                ? dayEvents.map(ev => this.renderEventRow(ev)).join('')
                                : '<div style="font-size:0.82rem;color:var(--text-muted);padding:16px 6px;text-align:center;">No events scheduled for this day.</div>'}
                        </div>
                    </div>
                </div>
            </div>
        `;
    },

    renderEventRow(ev) {
        return `
            <div style="padding:10px 12px;border-radius:12px;background:var(--bg-surface);border:1px solid var(--border-light);display:flex;justify-content:space-between;align-items:flex-start;gap:10px;">
                <div style="min-width:0;">
                    <div style="display:flex;align-items:center;gap:6px;flex-wrap:wrap;">
                        <span class="mc-cal-pill ${MediAPI.esc(ev.colorKey || 'blue')}">${MediAPI.esc(ev.timeLabel || '')}</span>
                        <strong style="font-size:0.83rem;">${MediAPI.esc(ev.title)}</strong>
                    </div>
                    <div style="font-size:0.75rem;color:var(--text-secondary);margin-top:3px;">${MediAPI.esc(ev.subtitle || '')}</div>
                </div>
                ${ev.navigateRoute ? `<button type="button" class="btn btn-sm btn-outline" onclick="CalendarModule.openEvent('${MediAPI.esc(ev.navigateRoute)}','${MediAPI.esc(ev.navigateTab || '')}')">Open</button>` : ''}
            </div>
        `;
    },

    openEvent(route, tab) {
        if (route === 'docslot' && tab && window.DocSlotModule) DocSlotModule.activeTab = tab;
        if (window.AppShell) AppShell.navigate(route);
    },

    selectDate(ds) {
        this.selectedDate = ds;
        this.draw();
    },

    setView(v) {
        this.viewMode = v;
        this.draw();
    },

    setFilter(cat) {
        this.filterCategory = cat;
        this.draw();
    },

    stepMonth(delta) {
        const dt = new Date(this.currentYear, this.currentMonth + delta, 1);
        this.currentYear = dt.getFullYear();
        this.currentMonth = dt.getMonth();
        this.mount(this.targetEl);
    },

    goToday() {
        const now = new Date();
        this.currentYear = now.getFullYear();
        this.currentMonth = now.getMonth();
        this.selectedDate = this.todayDate || now.toISOString().slice(0, 10);
        this.mount(this.targetEl);
    }
};
