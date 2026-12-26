/**
 * Feature One: Voice-Based Healthcare Assistant
 * - Never auto-activates microphone on page load
 * - Requires informed consent before browser Web Speech API capture
 * - English SpeechRecognition (en-IN) + Text Fallback
 * - Strict backend allowlist + confirmation gates before sensitive actions
 * - Zero raw audio storage; Privacy Mode blocks speaking confidential records aloud
 */
window.VoiceAssistantModule = {
    recognition: null,
    listening: false,
    prefs: { voiceConsentAccepted: false, privacyMode: true, preferredLanguage: 'en', voiceEnabledGlobal: true },
    transcriptHistory: [],

    SPEECH_LOCALES: { en: 'en-IN', ta: 'ta-IN', hi: 'hi-IN', te: 'te-IN', ml: 'ml-IN' },

    init() {
        const fab = document.getElementById('voiceFabBtn');
        if (fab) {
            fab.onclick = () => this.openModal();
        }
    },

    stopListening() {
        this.listening = false;
        if (this.recognition) {
            try { this.recognition.abort(); } catch (_) {}
            this.recognition = null;
        }
        const wave = document.getElementById('vaWaveBox');
        const statusTxt = document.getElementById('vaListenState');
        if (wave) wave.classList.remove('active');
        if (statusTxt) statusTxt.textContent = 'Microphone idle';
    },

    closeModal() {
        this.stopListening();
        MediAPI.closeModal();
    },

    async openModal() {
        MediAPI.showModal(MediAPI.loading('Loading Voice Healthcare Assistant...'));
        try {
            const res = await MediAPI.get('api/voice/preferences');
            this.prefs = res.data || this.prefs;
        } catch (_) {}

        if (this.prefs.voiceEnabledGlobal === false) {
            MediAPI.showModal(`
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                    <h3>Voice Healthcare Assistant</h3>
                    <button class="modal-close" onclick="VoiceAssistantModule.closeModal()">&times;</button>
                </div>
                <div class="pay-state-box state-FAILED">Voice Assistant is currently disabled by Hospital Administration. Use standard navigation or EmergencyConnect.</div>
            `);
            return;
        }

        const speechSupported = !!(window.SpeechRecognition || window.webkitSpeechRecognition);

        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;">
                <div>
                    <h3 style="margin:0;">MediCare Voice Healthcare Assistant</h3>
                    <div style="font-size:0.78rem;color:#64748b;">Allowlisted Navigation &amp; Queries &bull; No Audio Saved &bull; Zero Medical Diagnosis</div>
                </div>
                <button class="modal-close" onclick="VoiceAssistantModule.closeModal()">&times;</button>
            </div>

            ${!this.prefs.voiceConsentAccepted ? `
                <div class="vc-consent-box" id="vaConsentCard">
                    <div style="font-weight:700;color:#0f172a;">Voice Processing &amp; Privacy Disclosure</div>
                    <p style="margin:0;font-size:0.82rem;color:#334155;">
                        Speech recognition uses your browser's Web Speech API when permitted. MediCare never stores raw audio recordings, never uses voice alone to authenticate or authorize payments, and keeps Privacy Mode ON so confidential medical records are never read aloud by default.
                    </p>
                    <label style="display:flex;align-items:center;gap:8px;font-size:0.82rem;cursor:pointer;">
                        <input type="checkbox" id="vaConsentChk">
                        <span>I consent to optional browser speech processing under this privacy policy.</span>
                    </label>
                    <button type="button" class="btn btn-sm btn-primary" id="vaSaveConsentBtn">Enable Voice Input</button>
                </div>
            ` : ''}

            <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap;margin-bottom:10px;padding:10px 12px;border-radius:12px;background:var(--bg-subtle);border:1px solid var(--border-light);">
                <span style="font-size:0.78rem;font-weight:700;">Speech Language: English (en-IN)</span>
                <label style="display:flex;align-items:center;gap:6px;font-size:0.78rem;cursor:pointer;">
                    <input type="checkbox" id="vaPrivacyChk" ${this.prefs.privacyMode !== false ? 'checked' : ''}>
                    <span>Privacy Mode (Mute confidential readout)</span>
                </label>
            </div>

            <div style="text-align:center;padding:14px;border-radius:14px;background:linear-gradient(135deg,#0b162c,#0d3b66);color:#fff;margin-bottom:10px;">
                <div class="vc-wave-box" id="vaWaveBox">
                    <span></span><span></span><span></span><span></span><span></span><span></span><span></span>
                </div>
                <div id="vaListenState" style="font-size:0.82rem;color:#bae6fd;margin:6px 0 10px;">
                    ${speechSupported ? 'Click Start Microphone when ready (Permission requested only on click)' : 'Web Speech API unavailable in this browser — use text command input below.'}
                </div>
                <div style="display:flex;justify-content:center;gap:8px;flex-wrap:wrap;">
                    <button type="button" class="btn btn-sm btn-primary" id="vaMicStartBtn" ${(!speechSupported || !this.prefs.voiceConsentAccepted) ? 'disabled' : ''}>Start Microphone</button>
                    <button type="button" class="btn btn-sm btn-danger" id="vaMicStopBtn">Stop Listening</button>
                    <button type="button" class="btn btn-sm btn-outline" style="color:#fff;border-color:rgba(255,255,255,0.4);" id="vaClearBtn">Clear</button>
                    ${this.prefs.voiceConsentAccepted ? `<button type="button" class="btn btn-sm btn-outline" style="color:#fecdd3;border-color:#fda4af;" id="vaWithdrawConsentBtn">Withdraw Consent</button>` : ''}
                </div>
            </div>

            <form id="vaTextForm" style="display:flex;gap:8px;margin-bottom:10px;">
                <input type="text" id="vaTextInput" class="input" placeholder="Try: &quot;Show my medicines&quot;, &quot;Book a doctor&quot;, &quot;Find O+ donors&quot;, &quot;Find nearby hospitals&quot;">
                <button type="submit" class="btn btn-sm btn-primary">Run Command</button>
            </form>

            <div id="vaConfirmSlot" style="margin-bottom:10px;"></div>
            <div id="vaChatFeed" style="max-height:190px;overflow-y:auto;display:grid;gap:8px;">
                ${this.renderFeedHtml()}
            </div>
        `);

        const saveConsentBtn = document.getElementById('vaSaveConsentBtn');
        if (saveConsentBtn) {
            saveConsentBtn.onclick = async () => {
                if (!document.getElementById('vaConsentChk').checked) {
                    MediAPI.toast('Tick the voice consent checkbox first.', 'error');
                    return;
                }
                await MediAPI.put('api/voice/preferences', {
                    voiceConsentAccepted: true,
                    preferredLanguage: 'en',
                    privacyMode: document.getElementById('vaPrivacyChk').checked
                });
                MediAPI.toast('Voice consent recorded.', 'success');
                this.openModal();
            };
        }

        const withdrawBtn = document.getElementById('vaWithdrawConsentBtn');
        if (withdrawBtn) {
            withdrawBtn.onclick = async () => {
                this.stopListening();
                await MediAPI.put('api/voice/preferences', {
                    voiceConsentAccepted: false,
                    preferredLanguage: 'en',
                    privacyMode: true
                });
                MediAPI.toast('Voice consent withdrawn & mic disabled.', 'info');
                this.openModal();
            };
        }

        document.getElementById('vaPrivacyChk').onchange = async (e) => {
            this.prefs.privacyMode = e.target.checked;
            try {
                await MediAPI.put('api/voice/preferences', {
                    voiceConsentAccepted: !!this.prefs.voiceConsentAccepted,
                    preferredLanguage: 'en',
                    privacyMode: e.target.checked
                });
            } catch (_) {}
        };

        document.getElementById('vaMicStartBtn').onclick = () => this.startBrowserSpeech();
        document.getElementById('vaMicStopBtn').onclick = () => this.stopListening();
        document.getElementById('vaClearBtn').onclick = () => {
            this.transcriptHistory = [];
            document.getElementById('vaConfirmSlot').innerHTML = '';
            document.getElementById('vaChatFeed').innerHTML = '';
        };
        document.getElementById('vaTextForm').onsubmit = async (e) => {
            e.preventDefault();
            const txt = document.getElementById('vaTextInput').value.trim();
            if (!txt) return;
            document.getElementById('vaTextInput').value = '';
            await this.submitCommand(txt, false);
        };
    },

    startBrowserSpeech() {
        const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
        if (!SR) {
            MediAPI.toast('Web Speech API unsupported in this browser; please use text fallback.', 'error');
            return;
        }
        this.stopListening();
        const rec = new SR();
        rec.lang = 'en-IN';
        rec.interimResults = false;
        rec.maxAlternatives = 1;
        rec.onstart = () => {
            this.listening = true;
            const wave = document.getElementById('vaWaveBox');
            const st = document.getElementById('vaListenState');
            if (wave) wave.classList.add('active');
            if (st) st.textContent = `Listening (${rec.lang})... Speak clearly now.`;
        };
        rec.onresult = async (ev) => {
            const spoken = ev.results && ev.results[0] && ev.results[0][0] ? ev.results[0][0].transcript : '';
            this.stopListening();
            if (spoken) await this.submitCommand(spoken, true);
        };
        rec.onerror = (ev) => {
            this.stopListening();
            const st = document.getElementById('vaListenState');
            const msg = ev.error === 'not-allowed'
                ? 'Microphone permission denied. Enable mic access or use text input fallback.'
                : `Speech error (${ev.error}). You may use text command input below.`;
            if (st) st.textContent = msg;
        };
        rec.onend = () => this.stopListening();
        this.recognition = rec;
        try { rec.start(); } catch (_) {}
    },

    async submitCommand(utterance, isSpeech) {
        const lang = 'en';
        this.transcriptHistory.unshift({ who: 'You', text: utterance });
        try {
            const res = await MediAPI.post('api/voice/command', { utterance, languageCode: lang, isSpeech });
            const d = res.data || {};
            this.transcriptHistory.unshift({ who: 'MediCare Assistant', text: d.replyText || 'Done.', intent: d.intent });

            const feed = document.getElementById('vaChatFeed');
            if (feed) feed.innerHTML = this.renderFeedHtml();

            if (d.requiresConfirmation && d.confirmActionType === 'CREATE_MEDICINE_REMINDER' && d.extracted) {
                this.renderConfirmMedicineCard(d.extracted);
            } else if (d.requiresConfirmation && d.confirmActionType === 'START_DOCSLOT_BOOKING') {
                this.renderConfirmBookingCard(d);
            } else if (d.navigateRoute) {
                if (d.navigateTab && window.DocSlotModule && d.navigateRoute === 'docslot') DocSlotModule.activeTab = d.navigateTab;
                if (d.navigateTab && window.BloodLinkModule && d.navigateRoute === 'bloodlink') BloodLinkModule.activeTab = d.navigateTab;
                AppShell.navigate(d.navigateRoute);
            }

            if (d.speakAloud && !this.prefs.privacyMode && window.speechSynthesis) {
                const u = new SpeechSynthesisUtterance(d.replyText);
                u.lang = this.SPEECH_LOCALES[lang] || 'en-IN';
                window.speechSynthesis.speak(u);
            }
        } catch (err) {
            this.transcriptHistory.unshift({ who: 'Security Notice', text: err.message });
            const feed = document.getElementById('vaChatFeed');
            if (feed) feed.innerHTML = this.renderFeedHtml();
        }
    },

    renderConfirmMedicineCard(ext) {
        const slot = document.getElementById('vaConfirmSlot');
        if (!slot) return;
        slot.innerHTML = `
            <div style="padding:12px;border-radius:12px;background:#f0fdf9;border:1.5px solid #5eead4;">
                <div style="font-weight:700;font-size:0.84rem;margin-bottom:6px;">Confirm New Medicine Reminder</div>
                <div style="display:grid;grid-template-columns:1fr 1fr;gap:6px;margin-bottom:8px;">
                    <input type="text" id="vaMedName" class="input" value="${MediAPI.esc(ext.medicineName)}" placeholder="Medicine Name">
                    <input type="time" id="vaMedTime" class="input" value="${MediAPI.esc(ext.scheduledTime)}">
                    <input type="text" id="vaMedDose" class="input" value="${MediAPI.esc(ext.dosage)}" placeholder="Dosage">
                    <input type="text" id="vaMedFreq" class="input" value="${MediAPI.esc(ext.frequency)}" placeholder="Frequency">
                </div>
                <div style="display:flex;justify-content:flex-end;gap:8px;">
                    <button type="button" class="btn btn-sm btn-outline" onclick="document.getElementById('vaConfirmSlot').innerHTML=''">Cancel</button>
                    <button type="button" class="btn btn-sm btn-success" id="vaConfirmMedSave">Confirm &amp; Save Reminder</button>
                </div>
            </div>
        `;
        document.getElementById('vaConfirmMedSave').onclick = async () => {
            const today = new Date().toISOString().slice(0, 10);
            const end = new Date(Date.now() + 30 * 86400000).toISOString().slice(0, 10);
            try {
                await MediAPI.post('api/meditrack/medicines', {
                    medicineName: document.getElementById('vaMedName').value.trim(),
                    dosage: document.getElementById('vaMedDose').value.trim(),
                    formType: 'Tablet',
                    frequency: document.getElementById('vaMedFreq').value.trim(),
                    instructions: 'Added via confirmed Voice Assistant draft',
                    stockQuantity: 15,
                    refillThreshold: 5,
                    startDate: today,
                    endDate: end,
                    timings: [document.getElementById('vaMedTime').value]
                });
                MediAPI.toast('Medicine reminder verified & saved to MediTrack!', 'success');
                this.closeModal();
                AppShell.navigate('meditrack');
            } catch (err) { MediAPI.toast(err.message, 'error'); }
        };
    },

    renderConfirmBookingCard(d) {
        const slot = document.getElementById('vaConfirmSlot');
        if (!slot) return;
        slot.innerHTML = `
            <div style="padding:12px;border-radius:12px;background:#f0f9ff;border:1.5px solid #7dd3fc;display:flex;justify-content:space-between;align-items:center;gap:10px;">
                <span style="font-size:0.82rem;">Proceed to DocSlot to choose a specialist, time slot, and complete &#8377;200 UPI payment?</span>
                <button type="button" class="btn btn-sm btn-primary" id="vaGoDocSlotBtn">Open DocSlot Booking</button>
            </div>
        `;
        document.getElementById('vaGoDocSlotBtn').onclick = () => {
            DocSlotModule.activeTab = 'discover';
            this.closeModal();
            AppShell.navigate('docslot');
        };
    },

    renderFeedHtml() {
        return this.transcriptHistory.slice(0, 8).map(item => `
            <div style="padding:8px 10px;border-radius:10px;background:${item.who === 'You' ? '#f1f5f9' : '#f0f9ff'};font-size:0.8rem;">
                <strong>${MediAPI.esc(item.who)}${item.intent ? ` (${MediAPI.esc(item.intent)})` : ''}:</strong> ${MediAPI.esc(item.text)}
            </div>
        `).join('');
    }
};
