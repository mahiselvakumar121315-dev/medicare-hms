/**
 * MediCare Multi-Language Healthcare Manager
 * Instant runtime localization across Login, Register, Topbar, Sidebar, Profiles & All Modules.
 */
window.MediLang = {
    currentLang: 'en',
    LABELS: {
        en: 'English',
        ta: 'தமிழ் (Tamil)',
        hi: 'हिन्दी (Hindi)',
        te: 'తెలుగు (Telugu)',
        ml: 'മലയാളം (Malayalam)'
    },
    LOCALE_MAP: {
        en: 'en-IN',
        ta: 'ta-IN',
        hi: 'hi-IN',
        te: 'te-IN',
        ml: 'ml-IN'
    },

    async init(preferredLang = null) {
        let lang = preferredLang || localStorage.getItem('medicare_lang') || 'en';
        if (!MediTranslationLoader.ALLOWED.includes(lang)) lang = 'en';
        await MediTranslationLoader.load('en');
        if (lang !== 'en') await MediTranslationLoader.load(lang);
        this.currentLang = lang;
        document.documentElement.lang = lang;
        this.applyToDom();
        this.syncSelectors();
        return lang;
    },

    t(key, fallbackText = null) {
        return MediTranslationLoader.get(this.currentLang, key, fallbackText);
    },

    formatDate(dateStr) {
        if (!dateStr) return '—';
        try {
            const d = new Date(dateStr);
            if (isNaN(d.getTime())) return String(dateStr);
            return new Intl.DateTimeFormat(this.LOCALE_MAP[this.currentLang] || 'en-IN', {
                year: 'numeric', month: 'short', day: 'numeric'
            }).format(d);
        } catch (_) {
            return String(dateStr);
        }
    },

    formatNumber(num) {
        const n = Number(num);
        if (isNaN(n)) return String(num);
        try {
            return new Intl.NumberFormat(this.LOCALE_MAP[this.currentLang] || 'en-IN').format(n);
        } catch (_) {
            return String(num);
        }
    },

    async setLanguage(code, persistToServer = true) {
        const next = MediTranslationLoader.ALLOWED.includes(code) ? code : 'en';
        await MediTranslationLoader.load(next);
        this.currentLang = next;
        localStorage.setItem('medicare_lang', next);
        document.documentElement.lang = next;
        this.applyToDom();
        this.syncSelectors();

        if (persistToServer && window.MediAPI && window.AppShell && AppShell.currentUser) {
            try {
                await MediAPI.put('api/preferences/language', { languageCode: next });
                AppShell.currentUser.preferredLanguage = next;
            } catch (_) {}
        }
        window.dispatchEvent(new CustomEvent('medicare:language-changed', { detail: { languageCode: next } }));
    },

    syncSelectors() {
        document.querySelectorAll('.mc-lang-select').forEach(sel => {
            if (sel.value !== this.currentLang) sel.value = this.currentLang;
        });
    },

    applyToDom(root = document) {
        root.querySelectorAll('[data-i18n]').forEach(el => {
            const key = el.getAttribute('data-i18n');
            const translated = this.t(key, el.textContent);
            // Safe text-only insertion (XSS protected)
            el.textContent = translated;
        });
        root.querySelectorAll('[data-i18n-placeholder]').forEach(el => {
            const key = el.getAttribute('data-i18n-placeholder');
            el.setAttribute('placeholder', this.t(key, el.getAttribute('placeholder') || ''));
        });
        root.querySelectorAll('[data-i18n-aria]').forEach(el => {
            const key = el.getAttribute('data-i18n-aria');
            el.setAttribute('aria-label', this.t(key, el.getAttribute('aria-label') || ''));
        });
    },

    selectorHtml(idAttr = 'mcLangSelect') {
        return `<select id="${idAttr}" class="mc-lang-select input" aria-label="${this.t('common.language', 'Language')}" style="width:auto;min-width:138px;padding:6px 10px;font-size:0.8rem;">
            ${Object.entries(this.LABELS).map(([k, v]) => `<option value="${k}" ${this.currentLang === k ? 'selected' : ''}>${v}</option>`).join('')}
        </select>`;
    }
};

document.addEventListener('change', (e) => {
    if (e.target && e.target.classList && e.target.classList.contains('mc-lang-select')) {
        MediLang.setLanguage(e.target.value, true);
    }
});
