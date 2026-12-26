/**
 * Feature One (v6): MediCare AI Medical Assistant Chatbot
 * - Bottom-right floating button & responsive panel
 * - Welcome message + 8 suggested question chips
 * - English / Tamil + regional language support
 * - Emergency fast-path (112 / 108 + EmergencyConnect)
 * - Consent bar, typing indicator, error/retry, clear chat
 */
window.AiChatbotModule = {
    isOpen: false,
    initialized: false,
    consentAccepted: false,
    externalAiConfigured: false,
    lang: 'en',
    lastFailedMsg: null,

    SUGGESTIONS: [
        'What is blood pressure?',
        'What is diabetes?',
        'How can I maintain a healthy lifestyle?',
        'What is this medicine used for?',
        'How do I book a doctor appointment?',
        'How do I check my medicine reminders?',
        'How can I find nearby hospitals?',
        'How do I view my health records?'
    ],

    init() {
        if (this.initialized) return;
        this.initialized = true;
        this.lang = 'en';
        this.renderDom();
    },

    renderDom() {
        if (!document.getElementById('aiChatbotFabBtn')) {
            const fab = document.createElement('button');
            fab.id = 'aiChatbotFabBtn';
            fab.className = 'chatbot-fab-btn';
            fab.title = 'MediCare AI Assistant';
            fab.setAttribute('aria-label', 'Open MediCare AI Assistant');
            fab.innerHTML = `
                <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"/>
                    <path d="M9 10h.01M12 10h.01M15 10h.01"/>
                </svg>
                <span class="chatbot-fab-dot" aria-hidden="true"></span>
            `;
            fab.onclick = () => this.toggle();
            document.body.appendChild(fab);
        }

        if (!document.getElementById('aiChatPanel')) {
            const panel = document.createElement('section');
            panel.id = 'aiChatPanel';
            panel.className = 'ai-chat-panel hidden';
            panel.setAttribute('aria-label', 'MediCare AI Medical Assistant');
            panel.innerHTML = `
                <div class="ai-chat-header">
                    <div style="display:flex;align-items:center;gap:9px;">
                        <div style="width:32px;height:32px;border-radius:10px;background:rgba(255,255,255,0.16);display:grid;place-items:center;">
                            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2.2"><path d="M12 2a7 7 0 0 1 7 7v4a3 3 0 0 1-3 3h-1l-3 3-3-3H8a3 3 0 0 1-3-3V9a7 7 0 0 1 7-7z"/></svg>
                        </div>
                        <div>
                            <div style="font-size:0.9rem;font-weight:700;line-height:1.1;">MediCare AI Assistant</div>
                            <div class="ai-chat-status"><span class="ai-chat-status-dot"></span> <span id="aiStatusLabel">Online &bull; Clinical Safety Guard</span></div>
                        </div>
                    </div>
                    <div style="display:flex;align-items:center;gap:5px;">
                        <button type="button" id="aiClearBtn" title="Clear Chat" style="border:none;background:rgba(255,255,255,0.16);color:#fff;border-radius:8px;padding:4px 7px;font-size:0.72rem;cursor:pointer;">Clear</button>
                        <button type="button" id="aiCloseBtn" title="Close" aria-label="Close Chat" style="border:none;background:rgba(255,255,255,0.16);color:#fff;border-radius:8px;width:26px;height:26px;cursor:pointer;font-size:1rem;">&times;</button>
                    </div>
                </div>
                <div class="ai-chat-consent-bar" id="aiConsentBar">
                    <span id="aiConsentNote">Educational guide only (never replaces a doctor). External AI is opt-in.</span>
                    <button type="button" class="btn btn-sm btn-outline" id="aiConsentBtn" style="padding:3px 8px;font-size:0.7rem;">Allow AI</button>
                </div>
                <div class="ai-chat-body" id="aiChatMessages"></div>
                <div class="ai-chip-row" id="aiChipRow">
                    ${this.SUGGESTIONS.map(q => `<button type="button" class="ai-chip">${MediAPI.esc(q)}</button>`).join('')}
                </div>
                <form class="ai-chat-footer" id="aiChatForm">
                    <input type="text" id="aiChatInput" class="input" maxlength="1000" placeholder="Ask health or MediCare question..." style="flex:1;height:38px;font-size:0.84rem;">
                    <button type="submit" class="btn btn-primary btn-sm" id="aiSendBtn" style="height:38px;">Send</button>
                </form>
            `;
            document.body.appendChild(panel);

            document.getElementById('aiCloseBtn').onclick = () => this.toggle(false);
            document.getElementById('aiClearBtn').onclick = () => this.clearChat();
            document.getElementById('aiConsentBtn').onclick = async () => {
                const next = !this.consentAccepted;
                try {
                    await MediAPI.put('api/chatbot/consent', { aiConsentAccepted: next, languageCode: this.lang });
                    this.consentAccepted = next;
                    this.syncConsentBar();
                    MediAPI.toast(next ? 'External AI provider consent enabled (no health records shared).' : 'External AI consent withdrawn; using Medical KB.', 'info');
                } catch (err) {
                    MediAPI.toast(err.message, 'error');
                }
            };
            document.querySelectorAll('#aiChipRow .ai-chip').forEach(btn => {
                btn.onclick = () => {
                    document.getElementById('aiChatInput').value = btn.textContent;
                    this.send();
                };
            });
            document.getElementById('aiChatForm').onsubmit = (e) => { e.preventDefault(); this.send(); };
        }
    },

    async toggle(forceOpen) {
        const panel = document.getElementById('aiChatPanel');
        this.isOpen = typeof forceOpen === 'boolean' ? forceOpen : panel.classList.contains('hidden');
        panel.classList.toggle('hidden', !this.isOpen);
        if (this.isOpen) {
            await this.loadHistory();
            document.getElementById('aiChatInput').focus();
        }
    },

    async loadHistory() {
        const box = document.getElementById('aiChatMessages');
        try {
            const res = await MediAPI.get('api/chatbot/history');
            const d = res.data || {};
            this.consentAccepted = !!d.aiConsentAccepted;
            this.externalAiConfigured = !!d.externalAiConfigured;
            this.lang = 'en';
            this.syncConsentBar();
            const msgs = d.messages || [];
            box.innerHTML = '';
            this.appendBubble('ASSISTANT', "Hello! I'm your MediCare AI Assistant. How can I help you today?", false, null, 'WELCOME');
            msgs.forEach(m => {
                this.appendBubble(m.sender, m.text, m.isEmergency, m.navigateRoute, m.providerUsed);
            });
            box.scrollTop = box.scrollHeight;
        } catch (err) {
            box.innerHTML = `<div class="ai-msg ai-msg-bot">Unable to load history (${MediAPI.esc(err.message)}).</div>`;
        }
    },

    syncConsentBar() {
        const note = document.getElementById('aiConsentNote');
        const btn = document.getElementById('aiConsentBtn');
        if (!note || !btn) return;
        if (!this.externalAiConfigured) {
            note.textContent = 'Reviewed Medical KB + MediCare Guide active (no external records sent).';
            btn.textContent = this.consentAccepted ? 'Opted In' : 'Opt In';
        } else if (this.consentAccepted) {
            note.textContent = 'External AI enabled (minimal query only; medical records stay private).';
            btn.textContent = 'Withdraw';
        } else {
            note.textContent = 'Using local KB. Opt in to allow external AI phrasing (no health records sent).';
            btn.textContent = 'Allow AI';
        }
    },

    appendBubble(sender, text, isEmergency = false, navRoute = null, providerUsed = null) {
        const box = document.getElementById('aiChatMessages');
        const div = document.createElement('div');
        div.className = `ai-msg ${sender === 'USER' ? 'ai-msg-user' : 'ai-msg-bot'} ${isEmergency ? 'ai-msg-emergency' : ''}`;
        let html = `<div>${MediAPI.esc(text)}</div>`;
        if (isEmergency) {
            html += `
                <div style="margin-top:8px;display:flex;gap:6px;flex-wrap:wrap;">
                    <a href="tel:112" class="btn btn-danger btn-sm" style="padding:4px 9px;font-size:0.74rem;">Call 112</a>
                    <a href="tel:108" class="btn btn-danger btn-sm" style="padding:4px 9px;font-size:0.74rem;">Ambulance 108</a>
                    <button type="button" class="btn btn-primary btn-sm" style="padding:4px 9px;font-size:0.74rem;" onclick="AiChatbotModule.openRoute('emergency')">Open EmergencyConnect</button>
                </div>`;
        } else if (navRoute) {
            html += `<div style="margin-top:7px;"><button type="button" class="btn btn-outline btn-sm" style="padding:3px 9px;font-size:0.73rem;" onclick="AiChatbotModule.openRoute('${MediAPI.esc(navRoute)}')">Open ${MediAPI.esc(navRoute.toUpperCase())} &rarr;</button></div>`;
        }
        if (sender === 'ASSISTANT' && providerUsed && providerUsed !== 'WELCOME') {
            html += `<div style="margin-top:4px;font-size:0.65rem;color:var(--text-muted);">Source: ${MediAPI.esc(providerUsed.replace(/_/g, ' '))}</div>`;
        }
        div.innerHTML = html;
        box.appendChild(div);
        box.scrollTop = box.scrollHeight;
    },

    openRoute(route) {
        if (window.innerWidth <= 640) this.toggle(false);
        if (window.AppShell) AppShell.navigate(route);
    },

    async send(retryText = null) {
        const inp = document.getElementById('aiChatInput');
        const msg = (retryText != null ? retryText : inp.value).trim();
        if (!msg) return;
        if (retryText == null) inp.value = '';
        this.lastFailedMsg = null;

        if (retryText == null) this.appendBubble('USER', msg);
        const box = document.getElementById('aiChatMessages');
        const typing = document.createElement('div');
        typing.className = 'ai-msg ai-msg-bot';
        typing.id = 'aiTypingIndicator';
        typing.innerHTML = '<span class="ai-typing-dots"><span></span><span></span><span></span></span>';
        box.appendChild(typing);
        box.scrollTop = box.scrollHeight;

        try {
            const res = await MediAPI.post('api/chatbot/message', { message: msg, languageCode: this.lang });
            typing.remove();
            const d = res.data || {};
            this.appendBubble('ASSISTANT', d.replyText || 'Response ready.', d.isEmergency, d.navigateRoute, d.providerUsed);
        } catch (err) {
            typing.remove();
            this.lastFailedMsg = msg;
            const errDiv = document.createElement('div');
            errDiv.className = 'ai-msg ai-msg-bot';
            errDiv.innerHTML = `
                <div style="color:#e11d48;font-weight:600;">${MediAPI.esc(err.message || 'Unable to reach assistant.')}</div>
                <button type="button" class="btn btn-outline btn-sm" style="margin-top:6px;padding:3px 9px;font-size:0.72rem;" onclick="AiChatbotModule.retryLast()">Retry</button>
            `;
            box.appendChild(errDiv);
            box.scrollTop = box.scrollHeight;
        }
    },

    retryLast() {
        if (this.lastFailedMsg) this.send(this.lastFailedMsg);
    },

    async clearChat() {
        try {
            await MediAPI.del('api/chatbot/history');
            await this.loadHistory();
            MediAPI.toast('Chat history cleared.', 'success');
        } catch (err) {
            MediAPI.toast(err.message, 'error');
        }
    }
};
