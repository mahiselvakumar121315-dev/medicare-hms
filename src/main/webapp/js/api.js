/**
 * MediCare API Client, UI Helpers, Modals, Toasts, and SVG Empty States
 */
window.MediAPI = {
    csrfToken: null,

    getCsrfToken() {
        if (this.csrfToken) return this.csrfToken;
        const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
        return m ? decodeURIComponent(m[1]) : null;
    },

    async request(url, options = {}) {
        const opts = {
            credentials: 'same-origin',
            ...options
        };
        const method = (opts.method || 'GET').toUpperCase();
        opts.headers = { ...(opts.headers || {}) };
        if (['POST', 'PUT', 'DELETE', 'PATCH'].includes(method)) {
            const csrf = this.getCsrfToken();
            if (csrf) opts.headers['X-CSRF-Token'] = csrf;
        }
        if (opts.body && !(opts.body instanceof FormData) && typeof opts.body === 'object') {
            opts.headers['Content-Type'] = 'application/json';
            opts.body = JSON.stringify(opts.body);
        }
        const resp = await fetch(url, opts);
        if (resp.status === 401 && !url.includes('api/auth/login')) {
            window.location.href = 'index.html';
            throw new Error('Session expired. Redirecting to login.');
        }
        const data = await resp.json().catch(() => ({ success: false, error: 'Invalid server response' }));
        if (data && data.data && data.data.csrfToken) {
            this.csrfToken = data.data.csrfToken;
        }
        if (!resp.ok || !data.success) {
            throw new Error(data.error || `Request failed (${resp.status})`);
        }
        return data;
    },

    get(url) { return this.request(url, { method: 'GET' }); },
    post(url, body) { return this.request(url, { method: 'POST', body }); },
    put(url, body) { return this.request(url, { method: 'PUT', body }); },
    del(url) { return this.request(url, { method: 'DELETE' }); },

    toast(message, type = 'info') {
        const container = document.getElementById('toastContainer');
        const el = document.createElement('div');
        el.className = `toast ${type}`;
        el.innerHTML = `<span>${this.esc(message)}</span>`;
        container.appendChild(el);
        setTimeout(() => el.remove(), 4200);
    },

    showModal(html) {
        const backdrop = document.getElementById('appModalBackdrop');
        const box = document.getElementById('appModalContent');
        box.innerHTML = html;
        backdrop.classList.remove('hidden');
    },

    closeModal() {
        document.getElementById('appModalBackdrop').classList.add('hidden');
    },

    confirm(title, message, confirmLabel = 'Confirm', danger = true) {
        return new Promise((resolve) => {
            this.showModal(`
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                    <h3>${this.esc(title)}</h3>
                    <button class="modal-close" id="mdlCancelX">&times;</button>
                </div>
                <p style="color:var(--text-secondary);font-size:0.92rem;margin-bottom:22px;">${this.esc(message)}</p>
                <div style="display:flex;justify-content:flex-end;gap:10px;">
                    <button class="btn btn-outline" id="mdlCancelBtn">Cancel</button>
                    <button class="btn ${danger ? 'btn-danger' : 'btn-primary'}" id="mdlConfirmBtn">${this.esc(confirmLabel)}</button>
                </div>
            `);
            const done = (val) => { this.closeModal(); resolve(val); };
            document.getElementById('mdlCancelX').onclick = () => done(false);
            document.getElementById('mdlCancelBtn').onclick = () => done(false);
            document.getElementById('mdlConfirmBtn').onclick = () => done(true);
        });
    },

    loading(text = 'Loading...') {
        return `<div class="loading-state"><div class="spinner"></div><span>${this.esc(text)}</span></div>`;
    },

    emptyState(title, subtitle) {
        return `
            <div class="empty-state">
                <svg width="56" height="56" viewBox="0 0 64 64" fill="none">
                    <circle cx="32" cy="32" r="28" fill="#e0f2fe"/>
                    <path d="M32 20v24M20 32h24" stroke="#0284c7" stroke-width="4" stroke-linecap="round"/>
                </svg>
                <h4 style="color:var(--text-primary);margin-bottom:4px;">${this.esc(title)}</h4>
                <p style="font-size:0.86rem;">${this.esc(subtitle)}</p>
            </div>
        `;
    },

    esc(v) {
        if (v === null || v === undefined) return '';
        return String(v)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    },

    initials(name) {
        if (!name) return 'MC';
        return name.split(/\s+/).filter(Boolean).slice(0, 2).map(w => w[0].toUpperCase()).join('');
    },

    statusBadge(status) {
        const s = (status || '').toUpperCase();
        const map = {
            TAKEN: 'badge-green', COMPLETED: 'badge-green', CONFIRMED: 'badge-green', AVAILABLE: 'badge-green', SUCCESS: 'badge-green', READY: 'badge-green',
            ISSUED: 'badge-teal', CHECKED_IN: 'badge-teal', ACCEPTED: 'badge-teal', PAID: 'badge-green', CREDIT_APPLIED: 'badge-teal', IN_CONSULTATION: 'badge-teal', IN_PROGRESS: 'badge-teal', DOCTOR_JOINED: 'badge-teal', PATIENT_JOINED: 'badge-teal',
            PENDING: 'badge-amber', WAITING: 'badge-amber', WAITING_ROOM: 'badge-amber', OFFERED: 'badge-purple',
            DELAYED: 'badge-orange', ON_BREAK: 'badge-yellow',
            INTERESTED: 'badge-blue', BUSY: 'badge-blue', VIDEO: 'badge-purple', IN_PERSON: 'badge-blue', ROOM_CREATED: 'badge-blue',
            FOLLOW_UP: 'badge-purple', RECENTLY_DONATED: 'badge-amber', BOOKED: 'badge-blue',
            MISSED: 'badge-red', CANCELLED: 'badge-red', FAILED: 'badge-red', REJECTED: 'badge-red', DECLINED: 'badge-red',
            NO_SHOW: 'badge-red', EXPIRED: 'badge-gray', USED: 'badge-gray', UNAVAILABLE: 'badge-gray',
            ON_LEAVE: 'badge-gray', OFFLINE: 'badge-gray',
            URGENT: 'badge-amber', CRITICAL_EMERGENCY: 'badge-emergency', NORMAL: 'badge-blue'
        };
        return `<span class="badge ${map[s] || 'badge-gray'}">${this.esc(s.replace(/_/g, ' '))}</span>`;
    }
};
