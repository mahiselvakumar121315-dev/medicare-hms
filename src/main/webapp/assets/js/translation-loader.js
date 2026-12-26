/**
 * Trusted Local Translation Loader
 * Loads translations strictly from assets/translations/<allowlistedCode>.json,
 * enforces English fallback for missing keys, and never evaluates strings as HTML or JS.
 */
window.MediTranslationLoader = {
    ALLOWED: ['en', 'ta', 'hi', 'te', 'ml'],
    cache: {},
    missingKeys: new Set(),

    async load(code) {
        const lang = this.ALLOWED.includes(code) ? code : 'en';
        if (!this.cache['en']) {
            this.cache['en'] = await this.fetchSafe('assets/translations/en.json');
        }
        if (lang !== 'en' && !this.cache[lang]) {
            this.cache[lang] = await this.fetchSafe(`assets/translations/${lang}.json`);
        }
        return this.cache[lang] || this.cache['en'];
    },

    async fetchSafe(url) {
        try {
            const resp = await fetch(url, { credentials: 'same-origin' });
            if (!resp.ok) return {};
            const json = await resp.json();
            return (json && typeof json === 'object') ? json : {};
        } catch (_) {
            return {};
        }
    },

    sanitizePlainText(val) {
        // Never allow script/HTML execution inside translation values
        if (val === null || val === undefined) return '';
        return String(val).replace(/[<>]/g, '');
    },

    resolveKey(bundle, key) {
        if (!bundle || !key) return null;
        const parts = key.split('.');
        let cur = bundle;
        for (const p of parts) {
            if (cur && typeof cur === 'object' && Object.prototype.hasOwnProperty.call(cur, p)) {
                cur = cur[p];
            } else {
                return null;
            }
        }
        return typeof cur === 'string' ? this.sanitizePlainText(cur) : null;
    },

    get(lang, key, fallbackText = null) {
        const primary = this.resolveKey(this.cache[lang], key);
        if (primary !== null) return primary;
        if (lang && lang !== 'en') {
            this.missingKeys.add(`${lang}:${key}`);
        }
        const enVal = this.resolveKey(this.cache['en'], key);
        if (enVal !== null) return enVal;
        return fallbackText !== null ? String(fallbackText) : key;
    }
};
