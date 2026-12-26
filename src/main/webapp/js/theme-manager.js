/**
 * MediCare Global Light & Dark Theme Manager
 * - Supports LIGHT, DARK, and SYSTEM modes.
 * - Reads localStorage immediately (anti-FOUC) and syncs with MySQL /api/preferences/theme when authenticated.
 */
window.MediTheme = {
    mode: 'LIGHT',
    _mediaBound: false,

    initFast() {
        let saved = 'LIGHT';
        try {
            const raw = localStorage.getItem('medicare_theme');
            if (raw === 'LIGHT' || raw === 'DARK' || raw === 'SYSTEM') saved = raw;
        } catch (_) {}
        this.apply(saved, false);
        this.bindSystemListener();
    },

    bindSystemListener() {
        if (this._mediaBound || !window.matchMedia) return;
        this._mediaBound = true;
        const mq = window.matchMedia('(prefers-color-scheme: dark)');
        const onChange = () => {
            if (this.mode === 'SYSTEM') this.apply('SYSTEM', false);
        };
        if (mq.addEventListener) mq.addEventListener('change', onChange);
    },

    resolveEffective(mode) {
        if (mode === 'SYSTEM') {
            return (window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches) ? 'DARK' : 'LIGHT';
        }
        return mode === 'DARK' ? 'DARK' : 'LIGHT';
    },

    apply(mode, persistStorage = true) {
        const clean = (mode === 'DARK' || mode === 'SYSTEM') ? mode : 'LIGHT';
        this.mode = clean;
        const effective = this.resolveEffective(clean);
        document.documentElement.setAttribute('data-theme', effective === 'DARK' ? 'dark' : 'light');
        document.documentElement.setAttribute('data-theme-mode', clean);
        if (persistStorage) {
            try { localStorage.setItem('medicare_theme', clean); } catch (_) {}
        }
        this.syncControls();
    },

    async syncFromUser(serverMode) {
        if (serverMode && ['LIGHT', 'DARK', 'SYSTEM'].includes(serverMode)) {
            this.apply(serverMode, true);
            return;
        }
        if (window.MediAPI) {
            try {
                const res = await MediAPI.get('api/preferences/theme');
                if (res.data && res.data.themeMode) {
                    this.apply(res.data.themeMode, true);
                }
            } catch (_) {}
        }
    },

    async setMode(newMode, saveToServer = true) {
        this.apply(newMode, true);
        if (saveToServer && window.MediAPI && window.AppShell && AppShell.currentUser) {
            try {
                await MediAPI.put('api/preferences/theme', { themeMode: this.mode });
                AppShell.currentUser.preferredTheme = this.mode;
                MediAPI.toast(`Theme switched to ${this.mode.toLowerCase()} mode.`, 'success');
            } catch (err) {
                MediAPI.toast(err.message || 'Unable to save theme preference', 'error');
            }
        }
    },

    toggleLightDark() {
        const eff = this.resolveEffective(this.mode);
        const next = eff === 'DARK' ? 'LIGHT' : 'DARK';
        return this.setMode(next, true);
    },

    syncControls() {
        const eff = this.resolveEffective(this.mode);
        document.querySelectorAll('.mc-theme-toggle').forEach(btn => {
            btn.setAttribute('aria-pressed', eff === 'DARK' ? 'true' : 'false');
            btn.title = eff === 'DARK' ? 'Switch to Light Mode' : 'Switch to Dark Mode';
            const lbl = btn.querySelector('.mc-theme-label');
            if (lbl) lbl.textContent = eff === 'DARK' ? 'Light' : 'Dark';
            const ico = btn.querySelector('.mc-theme-ico');
            if (ico) ico.textContent = eff === 'DARK' ? '\u2600\uFE0F' : '\uD83C\uDF19';
        });
        document.querySelectorAll('.mc-theme-select').forEach(sel => {
            sel.value = this.mode;
        });
    }
};

MediTheme.initFast();
