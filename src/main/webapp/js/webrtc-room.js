/**
 * DocSlot Secure Video Consultation Module:
 * 1. Informed Consent & No-Recording Policy Screen
 * 2. Pre-Consultation Device Test (Camera, Mic selector + Audio Level Meter, Speaker Test, Network & HTTPS Check)
 * 3. Authenticated Waiting Room & Live WebRTC Room (DTLS/SRTP, Configurable STUN/TURN, Stats, Reconnect, Failure Reporting)
 * 4. Doctor Admit & Start, End Consultation, Digital Prescription Create/Edit (HealthCard Sync) & Audit History
 */
window.VideoRoomModule = {
    pollTimer: null,
    statsTimer: null,
    meterRaf: null,
    audioCtx: null,
    pc: null,
    localStream: null,
    roomToken: null,
    iceServers: [{ urls: 'stun:stun.l.google.com:19302' }],
    appointmentId: null,
    viewerRole: null,
    lastSeq: 0,
    camEnabled: true,
    micEnabled: true,
    speakerMuted: false,
    selectedCamId: '',
    selectedMicId: '',
    selectedSinkId: '',
    mediaReady: false,

    cleanup() {
        if (this.pollTimer) { clearInterval(this.pollTimer); this.pollTimer = null; }
        if (this.statsTimer) { clearInterval(this.statsTimer); this.statsTimer = null; }
        if (this.meterRaf) { cancelAnimationFrame(this.meterRaf); this.meterRaf = null; }
        if (this.audioCtx) { try { this.audioCtx.close(); } catch (_) {} this.audioCtx = null; }
        if (this.pc) { try { this.pc.close(); } catch (_) {} this.pc = null; }
        if (this.localStream) {
            this.localStream.getTracks().forEach(t => { try { t.stop(); } catch (_) {} });
            this.localStream = null;
        }
        this.roomToken = null;
        this.appointmentId = null;
        this.lastSeq = 0;
        this.mediaReady = false;
    },

    closeModal() {
        this.cleanup();
        MediAPI.closeModal();
        if (AppShell.currentRoute === 'docslot' && window.DocSlotModule) {
            DocSlotModule.render(document.getElementById('pageContent'), AppShell.currentUser);
        }
    },

    isSecureContextValid() {
        const h = window.location.hostname;
        return window.isSecureContext || window.location.protocol === 'https:' || h === 'localhost' || h === '127.0.0.1';
    },

    /* Standalone Pre-Call Device Test Screen (Section 7 / 20) */
    openDeviceCheckStandalone() {
        this.cleanup();
        this.openDeviceTestModal(null, null);
    },

    /* Primary Entry from Patient or Doctor Video Dashboard */
    async open(appointmentId) {
        this.cleanup();
        this.appointmentId = appointmentId;
        MediAPI.showModal(MediAPI.loading('Verifying appointment & security credentials...'));
        try {
            const stRes = await MediAPI.get(`api/video/${appointmentId}/state?sinceSeq=0`);
            const state = stRes.data;
            this.viewerRole = state.viewerRole;

            if (['CANCELLED', 'NO_SHOW'].includes(state.appointmentStatus) || ['CANCELLED', 'COMPLETED', 'EXPIRED', 'FAILED'].includes(state.consultationStatus)) {
                throw new Error(`Consultation room unavailable (Status: ${state.consultationStatus || state.appointmentStatus}).`);
            }

            if (state.viewerRole === 'PATIENT') {
                if (!state.patientConsentAccepted) {
                    this.renderConsentScreen(state);
                    return;
                }
                if (state.consultationStatus === 'IN_PROGRESS') {
                    // Patient reconnecting after refresh while call is already live
                    await this.enterRoomNow(appointmentId);
                    return;
                }
                this.openDeviceTestModal(appointmentId, state);
            } else {
                // Doctor joins directly into Consultation Control Room & activates local stream
                await this.enterRoomNow(appointmentId);
            }
        } catch (err) {
            MediAPI.showModal(`
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                    <h3>Video Consultation Access</h3>
                    <button class="modal-close" onclick="VideoRoomModule.closeModal()">&times;</button>
                </div>
                <div class="pay-state-box state-FAILED">${MediAPI.esc(err.message)}</div>
                <div class="emergency-disclaimer"><strong>Need immediate care?</strong> For medical emergencies, contact hospital emergency services instead of waiting for an online consultation.</div>
                <div style="display:flex;justify-content:flex-end;gap:8px;">
                    <button class="btn btn-outline" onclick="VideoRoomModule.openDeviceCheckStandalone()">Test Audio &amp; Video</button>
                    <button class="btn btn-outline" onclick="VideoRoomModule.closeModal()">Close</button>
                </div>
            `);
        }
    },

    /* Section 15: Patient Informed Consent & Strict No-Recording Policy */
    renderConsentScreen(room) {
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <div>
                    <h3 style="margin:0;">Video Consultation Consent</h3>
                    <div style="font-size:0.8rem;color:#64748b;">${MediAPI.esc(room.appointmentCode)} &bull; ${MediAPI.esc(room.doctorName)} (${MediAPI.esc(room.specialization)})</div>
                </div>
                <button class="modal-close" onclick="VideoRoomModule.closeModal()">&times;</button>
            </div>

            <div class="emergency-disclaimer">
                <span>&#9888;&#65039;</span>
                <div><strong>Emergency Notice:</strong> Online consultation is not for life-threatening emergencies. Contact emergency services (108 / hospital ER) immediately if urgent help is needed.</div>
            </div>

            <div class="vc-consent-box">
                <div style="font-weight:700;color:#0f172a;">Before starting your encrypted consultation, please confirm:</div>
                <ul style="margin:0;padding-left:18px;display:grid;gap:6px;color:#334155;">
                    <li>Real-time <strong>audio and video</strong> communication will be used for this medical consultation.</li>
                    <li>Browser <strong>camera and microphone permissions</strong> are required (handled through your browser controls).</li>
                    <li>Access is strictly limited to you and your assigned physician (<strong>${MediAPI.esc(room.doctorName)}</strong>).</li>
                    <li>Your clinical details and digital prescriptions are handled privately in <strong>HealthCard</strong>.</li>
                    <li>You may leave or end the video consultation at any time, and call quality depends on internet connectivity.</li>
                    <li><strong>No Automatic Recording:</strong> MediCare does <strong>NOT</strong> record audio/video streams, save streams, or take background screenshots.</li>
                </ul>
            </div>

            <label style="display:flex;align-items:flex-start;gap:10px;padding:10px;background:#f0f9ff;border-radius:10px;font-size:0.84rem;cursor:pointer;margin-bottom:14px;">
                <input type="checkbox" id="vcConsentChk" style="margin-top:3px;">
                <span>I understand and consent to the secure Video Consultation terms and No-Recording Privacy Policy.</span>
            </label>

            <div style="display:flex;justify-content:flex-end;gap:10px;">
                <button type="button" class="btn btn-outline" onclick="VideoRoomModule.closeModal()">Cancel</button>
                <button type="button" class="btn btn-primary" id="vcConsentNextBtn">I Consent &amp; Continue to Device Check &rarr;</button>
            </div>
        `);
        document.getElementById('vcConsentNextBtn').onclick = async () => {
            if (!document.getElementById('vcConsentChk').checked) {
                MediAPI.toast('Please tick the informed consent checkbox to continue.', 'error');
                return;
            }
            try {
                const res = await MediAPI.post(`api/video/${room.appointmentId}/consent`, { accepted: true });
                MediAPI.toast('Informed consent saved.', 'success');
                this.openDeviceTestModal(room.appointmentId, res.data);
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };
    },

    /* Section 7: Pre-Consultation Device Test */
    async openDeviceTestModal(appointmentId, room) {
        this.camEnabled = true;
        this.micEnabled = true;
        const secureOk = this.isSecureContextValid();
        const webRtcOk = !!(window.RTCPeerConnection && navigator.mediaDevices && navigator.mediaDevices.getUserMedia);
        const netOk = navigator.onLine !== false;

        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;">
                <div>
                    <h3 style="margin:0;">Pre-Consultation Device Test</h3>
                    <div style="font-size:0.78rem;color:#64748b;">
                        ${room ? `${MediAPI.esc(room.appointmentCode)} &bull; ${MediAPI.esc(room.doctorName)} &bull; ${MediAPI.esc(room.appointmentDate)} ${MediAPI.esc(room.timeSlot)}` : 'Standalone Camera, Microphone, Speaker & Connection Verification'}
                    </div>
                </div>
                <button class="modal-close" onclick="VideoRoomModule.closeModal()">&times;</button>
            </div>

            <div style="display:flex;gap:8px;flex-wrap:wrap;margin-bottom:10px;font-size:0.76rem;">
                <span id="dtCamBadge" class="badge badge-amber">Camera: Permission Required</span>
                <span id="dtMicBadge" class="badge badge-amber">Microphone: Permission Required</span>
                <span id="dtNetBadge" class="badge ${netOk ? 'badge-green' : 'badge-red'}">${netOk ? 'Internet Connected' : 'Connection Unavailable'}</span>
                <span class="badge ${secureOk && webRtcOk ? 'badge-green' : 'badge-red'}">${secureOk && webRtcOk ? 'Browser & HTTPS/WebRTC Ready' : 'Incompatible / Insecure Context'}</span>
            </div>

            <div style="position:relative;border-radius:14px;overflow:hidden;background:#0b162c;margin-bottom:10px;">
                <video id="dtPreviewVideo" autoplay muted playsinline style="width:100%;height:190px;object-fit:cover;display:block;"></video>
                <div class="vc-label">Camera Preview</div>
            </div>

            <div class="vc-device-grid">
                <div>
                    <label class="field-label">Select Camera</label>
                    <select id="dtCamSel" class="input"><option value="">Default Camera</option></select>
                </div>
                <div>
                    <label class="field-label">Select Microphone</label>
                    <select id="dtMicSel" class="input"><option value="">Default Microphone</option></select>
                    <div class="vc-mic-meter"><div class="vc-mic-meter-fill" id="dtMicBar"></div></div>
                </div>
            </div>

            <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap;margin-bottom:12px;">
                <div style="display:flex;gap:6px;flex-wrap:wrap;">
                    <button type="button" class="btn btn-sm btn-outline" id="dtReqPermBtn">Test Camera &amp; Mic</button>
                    <button type="button" class="btn btn-sm btn-outline" id="dtSpeakerBtn">Test Speaker Tone</button>
                    <button type="button" class="btn btn-sm btn-outline" id="dtPreCamBtn">Video: ON</button>
                    <button type="button" class="btn btn-sm btn-outline" id="dtPreMicBtn">Mic: ON</button>
                </div>
                <span id="dtHelpText" style="font-size:0.75rem;color:#64748b;"></span>
            </div>

            <div id="dtErrorBox" class="pay-state-box state-FAILED hidden"></div>

            <div style="display:flex;justify-content:flex-end;gap:10px;">
                <button type="button" class="btn btn-outline" onclick="VideoRoomModule.closeModal()">Close</button>
                ${appointmentId ? `<button type="button" class="btn btn-primary" id="dtEnterRoomBtn">Enter Secure Waiting Room &rarr;</button>` : ''}
            </div>
        `);

        const runMediaCheck = async () => {
            const errBox = document.getElementById('dtErrorBox');
            const camB = document.getElementById('dtCamBadge');
            const micB = document.getElementById('dtMicBadge');
            if (!webRtcOk || !secureOk) {
                errBox.textContent = 'WebRTC requires HTTPS (or localhost) and a modern supported browser.';
                errBox.classList.remove('hidden');
                return;
            }
            errBox.classList.add('hidden');
            try {
                if (this.localStream) this.localStream.getTracks().forEach(t => t.stop());
                const constraints = {
                    video: this.selectedCamId ? { deviceId: { exact: this.selectedCamId } } : true,
                    audio: this.selectedMicId ? { deviceId: { exact: this.selectedMicId } } : true
                };
                this.localStream = await navigator.mediaDevices.getUserMedia(constraints);
                const pv = document.getElementById('dtPreviewVideo');
                if (pv) pv.srcObject = this.localStream;
                this.localStream.getVideoTracks().forEach(t => { t.enabled = this.camEnabled; });
                this.localStream.getAudioTracks().forEach(t => { t.enabled = this.micEnabled; });
                this.mediaReady = true;

                if (camB) { camB.textContent = 'Camera Ready'; camB.className = 'badge badge-green'; }
                if (micB) { micB.textContent = 'Microphone Ready'; micB.className = 'badge badge-green'; }

                // Populate enumerated devices
                const devs = await navigator.mediaDevices.enumerateDevices();
                const cams = devs.filter(d => d.kind === 'videoinput');
                const mics = devs.filter(d => d.kind === 'audioinput');
                const camSel = document.getElementById('dtCamSel');
                const micSel = document.getElementById('dtMicSel');
                if (camSel && cams.length > 0) {
                    camSel.innerHTML = cams.map((c, idx) => `<option value="${MediAPI.esc(c.deviceId)}" ${c.deviceId === this.selectedCamId ? 'selected' : ''}>${MediAPI.esc(c.label || 'Camera ' + (idx + 1))}</option>`).join('');
                }
                if (micSel && mics.length > 0) {
                    micSel.innerHTML = mics.map((m, idx) => `<option value="${MediAPI.esc(m.deviceId)}" ${m.deviceId === this.selectedMicId ? 'selected' : ''}>${MediAPI.esc(m.label || 'Microphone ' + (idx + 1))}</option>`).join('');
                }
                this.startMicMeter();
            } catch (e) {
                if (camB) { camB.textContent = 'Device Permission Required'; camB.className = 'badge badge-red'; }
                if (micB) { micB.textContent = 'Device Permission Required'; micB.className = 'badge badge-red'; }
                errBox.textContent = 'Browser blocked or missing camera/microphone (' + e.name + '). Check OS/browser permissions and retry.';
                errBox.classList.remove('hidden');
            }
        };

        document.getElementById('dtReqPermBtn').onclick = runMediaCheck;
        document.getElementById('dtCamSel').onchange = (e) => { this.selectedCamId = e.target.value; runMediaCheck(); };
        document.getElementById('dtMicSel').onchange = (e) => { this.selectedMicId = e.target.value; runMediaCheck(); };
        document.getElementById('dtPreCamBtn').onclick = () => {
            this.camEnabled = !this.camEnabled;
            if (this.localStream) this.localStream.getVideoTracks().forEach(t => { t.enabled = this.camEnabled; });
            document.getElementById('dtPreCamBtn').textContent = 'Video: ' + (this.camEnabled ? 'ON' : 'OFF');
        };
        document.getElementById('dtPreMicBtn').onclick = () => {
            this.micEnabled = !this.micEnabled;
            if (this.localStream) this.localStream.getAudioTracks().forEach(t => { t.enabled = this.micEnabled; });
            document.getElementById('dtPreMicBtn').textContent = 'Mic: ' + (this.micEnabled ? 'ON' : 'MUTED');
        };
        document.getElementById('dtSpeakerBtn').onclick = () => {
            try {
                const AC = window.AudioContext || window.webkitAudioContext;
                const ctx = new AC();
                const osc = ctx.createOscillator();
                const gain = ctx.createGain();
                osc.type = 'sine';
                osc.frequency.setValueAtTime(528, ctx.currentTime);
                gain.gain.setValueAtTime(0.08, ctx.currentTime);
                osc.connect(gain);
                gain.connect(ctx.destination);
                osc.start();
                osc.stop(ctx.currentTime + 0.35);
                document.getElementById('dtHelpText').textContent = 'Played speaker test chime!';
                setTimeout(() => { try { ctx.close(); } catch (_) {} }, 500);
            } catch (_) {
                MediAPI.toast('Speaker audio test unavailable.', 'error');
            }
        };

        const enterBtn = document.getElementById('dtEnterRoomBtn');
        if (enterBtn && appointmentId) {
            enterBtn.onclick = async () => {
                if (this.meterRaf) { cancelAnimationFrame(this.meterRaf); this.meterRaf = null; }
                if (this.audioCtx) { try { this.audioCtx.close(); } catch (_) {} this.audioCtx = null; }
                await this.enterRoomNow(appointmentId);
            };
        }
    },

    startMicMeter() {
        if (!this.localStream || !this.localStream.getAudioTracks().length) return;
        try {
            const AC = window.AudioContext || window.webkitAudioContext;
            if (this.audioCtx) { try { this.audioCtx.close(); } catch (_) {} }
            const ctx = new AC();
            this.audioCtx = ctx;
            const src = ctx.createMediaStreamSource(this.localStream);
            const analyser = ctx.createAnalyser();
            analyser.fftSize = 256;
            src.connect(analyser);
            const data = new Uint8Array(analyser.frequencyBinCount);
            const loop = () => {
                const bar = document.getElementById('dtMicBar');
                if (!bar) return;
                analyser.getByteFrequencyData(data);
                let sum = 0;
                for (let i = 0; i < data.length; i++) sum += data[i];
                const pct = Math.min(100, Math.round((sum / data.length) * 1.8));
                bar.style.width = pct + '%';
                this.meterRaf = requestAnimationFrame(loop);
            };
            loop();
        } catch (_) {}
    },

    async enterRoomNow(appointmentId) {
        this.appointmentId = appointmentId;
        try {
            const joinRes = await MediAPI.post(`api/video/${appointmentId}/join`, {});
            const room = joinRes.data;
            this.roomToken = room.roomAccessToken;
            this.viewerRole = room.viewerRole;
            if (Array.isArray(room.iceServers) && room.iceServers.length > 0) {
                this.iceServers = room.iceServers;
            }
            this.renderShell(room);
            await this.initLocalMedia();
            this.startPolling();
        } catch (err) {
            MediAPI.showModal(`
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                    <h3>Waiting Room Notice</h3>
                    <button class="modal-close" onclick="VideoRoomModule.closeModal()">&times;</button>
                </div>
                <div class="pay-state-box state-FAILED">${MediAPI.esc(err.message)}</div>
                <div style="display:flex;justify-content:flex-end;">
                    <button class="btn btn-outline" onclick="VideoRoomModule.closeModal()">Close</button>
                </div>
            `);
        }
    },

    async renderShell(room) {
        const isDoc = this.viewerRole === 'DOCTOR';
        MediAPI.showModal(`
            <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:12px;margin-bottom:10px;">
                <div>
                    <h3 style="margin:0;">Encrypted Video Consultation Room</h3>
                    <div style="font-size:0.78rem;color:#64748b;">
                        ${MediAPI.esc(room.appointmentCode)} (${MediAPI.esc(room.tokenCode)}) &bull; DTLS-SRTP WebRTC &bull; No Automatic Recording
                    </div>
                </div>
                <button class="modal-close" onclick="VideoRoomModule.closeModal()">&times;</button>
            </div>

            <div class="vc-status-strip">
                <div>
                    <strong>${isDoc ? 'Patient: ' + MediAPI.esc(room.patientName) : MediAPI.esc(room.doctorName) + ' (' + MediAPI.esc(room.specialization) + ')'}</strong><br>
                    <span style="font-size:0.75rem;color:#64748b;">Scheduled: ${MediAPI.esc(room.appointmentDate)} ${MediAPI.esc(room.timeSlot)} &bull; Dr Status: ${MediAPI.statusBadge(room.doctorStatus || 'AVAILABLE')}</span>
                </div>
                <div style="display:flex;gap:6px;flex-wrap:wrap;align-items:center;">
                    <span id="vcRoomStateBadge">${MediAPI.statusBadge(room.consultationStatus)}</span>
                    <span id="vcNetBadge" class="badge badge-blue">Initializing WebRTC</span>
                    <span id="vcQualBadge" class="badge badge-gray">Quality: --</span>
                </div>
            </div>

            <div id="vcWaitingBanner" style="padding:12px 14px;border-radius:12px;background:#f0f9ff;border:1.5px solid #7dd3fc;color:#0369a1;font-size:0.86rem;font-weight:600;margin-bottom:10px;${room.consultationStatus === 'IN_PROGRESS' ? 'display:none;' : ''}">
                ${isDoc
                    ? (room.patientInWaitingRoom ? 'Patient is waiting in the Secure Waiting Room. Click "Admit & Start Call" below.' : 'Room ready. Waiting for patient to join waiting room (or admit when ready).')
                    : 'Your appointment is confirmed. Please wait for your doctor to join.' + (room.doctorStatus === 'DELAYED' ? ` (Doctor delayed ~${room.doctorDelayMinutes} mins)` : '')}
            </div>

            <div id="vcMediaPermBanner" style="font-size:0.76rem;color:#475569;margin-bottom:10px;display:flex;gap:12px;flex-wrap:wrap;align-items:center;">
                <span>Camera: <strong id="vcCamPerm">Checking...</strong></span>
                <span>Microphone: <strong id="vcMicPerm">Checking...</strong></span>
                <span>Network: <strong id="vcOnlineTxt">${navigator.onLine !== false ? 'Online' : 'Offline'}</strong></span>
                <span id="vcFallbackNotice" style="color:#be123c;"></span>
            </div>

            <div class="vc-video-stage">
                <div class="vc-remote-wrap">
                    <video id="vcRemoteVideo" autoplay playsinline style="width:100%;height:250px;object-fit:cover;border-radius:14px;background:#0b162c;"></video>
                    <div class="vc-label">${isDoc ? MediAPI.esc(room.patientName) : MediAPI.esc(room.doctorName)}</div>
                </div>
                <div class="vc-local-wrap">
                    <video id="vcLocalVideo" autoplay muted playsinline style="width:100%;height:110px;object-fit:cover;border-radius:10px;background:#1e293b;"></video>
                    <div class="vc-label">You (${isDoc ? 'Doctor' : 'Patient'})</div>
                </div>
            </div>

            <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap;margin-top:12px;">
                <div style="display:flex;gap:6px;flex-wrap:wrap;">
                    <button type="button" class="btn btn-sm btn-outline" id="vcToggleCamBtn">Camera: ${this.camEnabled ? 'ON' : 'OFF'}</button>
                    <button type="button" class="btn btn-sm btn-outline" id="vcToggleMicBtn">Mic: ${this.micEnabled ? 'ON' : 'MUTED'}</button>
                    <button type="button" class="btn btn-sm btn-outline" id="vcToggleSpkBtn">Speaker: ON</button>
                    <button type="button" class="btn btn-sm btn-outline" id="vcReconnectBtn">Reconnect</button>
                    <button type="button" class="btn btn-sm btn-outline" id="vcFailReportBtn" style="color:#be123c;border-color:#fecdd3;">Report Connection Failure</button>
                </div>
                <div style="display:flex;gap:8px;flex-wrap:wrap;">
                    ${isDoc && room.consultationStatus !== 'IN_PROGRESS' ? `<button type="button" class="btn btn-sm btn-primary" id="vcAdmitStartBtn">Admit &amp; Start Call</button>` : ''}
                    ${isDoc ? `<button type="button" class="btn btn-sm btn-danger" id="vcEndCallBtn">End Consultation</button>` : `<button type="button" class="btn btn-sm btn-outline" onclick="VideoRoomModule.closeModal()">Leave Waiting Room</button>`}
                </div>
            </div>

            ${isDoc ? `
                <div style="margin-top:14px;padding-top:12px;border-top:1px solid #e2e8f0;">
                    <div style="font-weight:700;font-size:0.88rem;margin-bottom:8px;">Doctor Review &amp; Digital Prescription (Synced to HealthCard)</div>
                    <form id="vcRxForm" style="display:grid;gap:8px;">
                        <input type="text" class="input" id="vcRxDiag" placeholder="Clinical notes / provisional assessment" value="${MediAPI.esc(room.doctorNotes || '')}" required>
                        <textarea class="input" id="vcRxMeds" rows="2" placeholder="Medication names & quantities..." required></textarea>
                        <div class="vc-device-grid" style="margin:0;">
                            <input type="text" class="input" id="vcRxDosage" placeholder="Dosage (e.g., 1-0-1 after food)">
                            <input type="text" class="input" id="vcRxDuration" placeholder="Duration (e.g., 7 days)">
                        </div>
                        <div class="vc-device-grid" style="margin:0;">
                            <input type="date" class="input" id="vcRxFollowUp" title="Follow-up date">
                            <input type="text" class="input" id="vcRxAdvice" placeholder="Follow-up & lifestyle advice">
                        </div>
                        <label style="display:flex;align-items:center;gap:8px;font-size:0.8rem;">
                            <input type="checkbox" id="vcRxConfirmChk" required>
                            <span>I have reviewed and electronically confirm this prescription as the treating physician.</span>
                        </label>
                        <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap;">
                            <input type="file" id="vcRxFile" accept=".pdf,.png,.jpg,.jpeg,.txt" style="font-size:0.78rem;">
                            <button type="submit" class="btn btn-sm btn-success">Confirm &amp; Issue Prescription</button>
                        </div>
                    </form>
                </div>
            ` : ''}
        `);

        document.getElementById('vcToggleCamBtn').onclick = () => this.toggleCamera();
        document.getElementById('vcToggleMicBtn').onclick = () => this.toggleMic();
        document.getElementById('vcToggleSpkBtn').onclick = () => this.toggleSpeaker();
        document.getElementById('vcReconnectBtn').onclick = () => this.reconnectIce();
        document.getElementById('vcFailReportBtn').onclick = async () => {
            const ok = await MediAPI.confirm('Report Video Connection Failure', 'Record this session as FAILED so it is not marked completed and safely close the room?', 'Mark Failed', true);
            if (!ok) return;
            try {
                await MediAPI.post(`api/video/${this.appointmentId}/fail`, { reason: 'Participant reported unrecoverable audio/video connectivity failure.' });
                MediAPI.toast('Connection failure logged cleanly.', 'info');
                this.closeModal();
            } catch (err) { MediAPI.toast(err.message, 'error'); }
        };

        const admitBtn = document.getElementById('vcAdmitStartBtn');
        if (admitBtn) {
            admitBtn.onclick = async () => {
                try {
                    const r = await MediAPI.post(`api/video/${this.appointmentId}/start`, {});
                    this.roomToken = r.data.roomAccessToken;
                    if (Array.isArray(r.data.iceServers)) this.iceServers = r.data.iceServers;
                    admitBtn.style.display = 'none';
                    document.getElementById('vcWaitingBanner').style.display = 'none';
                    document.getElementById('vcRoomStateBadge').innerHTML = MediAPI.statusBadge('IN_PROGRESS');
                    MediAPI.toast('Patient admitted & encrypted video call started!', 'success');
                    await this.startPeerAsCaller();
                } catch (err) {
                    MediAPI.toast(err.message, 'error');
                }
            };
        }

        const endBtn = document.getElementById('vcEndCallBtn');
        if (endBtn) {
            endBtn.onclick = async () => {
                const notes = (document.getElementById('vcRxDiag')?.value || '').trim() || 'Video consultation completed';
                try {
                    await MediAPI.post(`api/video/${this.appointmentId}/end`, { doctorNotes: notes });
                    MediAPI.toast('Consultation ended, room credentials invalidated & HealthCard prescription ready.', 'success');
                    this.closeModal();
                } catch (err) {
                    MediAPI.toast(err.message, 'error');
                }
            };
        }

        const rxForm = document.getElementById('vcRxForm');
        if (rxForm) {
            rxForm.onsubmit = async (e) => {
                e.preventDefault();
                if (!document.getElementById('vcRxConfirmChk').checked) {
                    MediAPI.toast('Doctor review confirmation is required before saving.', 'error');
                    return;
                }
                const fd = new FormData();
                fd.append('diagnosisNotes', document.getElementById('vcRxDiag').value.trim());
                fd.append('medicationsSummary', document.getElementById('vcRxMeds').value.trim());
                fd.append('dosageInstructions', document.getElementById('vcRxDosage').value.trim());
                fd.append('durationText', document.getElementById('vcRxDuration').value.trim());
                fd.append('followUpDate', document.getElementById('vcRxFollowUp').value);
                fd.append('clinicalAdvice', document.getElementById('vcRxAdvice').value.trim());
                fd.append('doctorConfirmed', 'true');
                const fileEl = document.getElementById('vcRxFile');
                if (fileEl && fileEl.files.length > 0) fd.append('file', fileEl.files[0]);
                try {
                    const res = await MediAPI.post(`api/video/${this.appointmentId}/prescription`, fd);
                    MediAPI.toast(`Verified Rx ${res.data.prescriptionCode} synced to HealthCard!`, 'success');
                    rxForm.reset();
                } catch (err) {
                    MediAPI.toast(err.message, 'error');
                }
            };
        }
    },

    async initLocalMedia() {
        const camEl = document.getElementById('vcCamPerm');
        const micEl = document.getElementById('vcMicPerm');
        const fbEl = document.getElementById('vcFallbackNotice');
        if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia || !this.isSecureContextValid()) {
            if (camEl) camEl.textContent = 'Unavailable';
            if (micEl) micEl.textContent = 'Unavailable';
            if (fbEl) fbEl.textContent = 'WebRTC requires HTTPS (or localhost) & browser camera/mic support.';
            return;
        }
        try {
            if (!this.localStream) {
                const constraints = {
                    video: this.selectedCamId ? { deviceId: { exact: this.selectedCamId } } : true,
                    audio: this.selectedMicId ? { deviceId: { exact: this.selectedMicId } } : true
                };
                this.localStream = await navigator.mediaDevices.getUserMedia(constraints);
            }
            this.localStream.getVideoTracks().forEach(t => { t.enabled = this.camEnabled; });
            this.localStream.getAudioTracks().forEach(t => { t.enabled = this.micEnabled; });
            const lv = document.getElementById('vcLocalVideo');
            if (lv) lv.srcObject = this.localStream;
            this.mediaReady = true;
            if (camEl) camEl.innerHTML = '<span style="color:#059669;">Granted</span>';
            if (micEl) micEl.innerHTML = '<span style="color:#059669;">Granted</span>';
        } catch (err) {
            if (camEl) camEl.innerHTML = '<span style="color:#e11d48;">Denied/Missing</span>';
            if (micEl) micEl.innerHTML = '<span style="color:#e11d48;">Denied/Missing</span>';
            if (fbEl) fbEl.textContent = 'Camera/Mic blocked (' + err.name + '). Please grant device permission and click Reconnect.';
        }
    },

    toggleCamera() {
        if (!this.localStream) { MediAPI.toast('No active camera stream.', 'error'); return; }
        this.camEnabled = !this.camEnabled;
        this.localStream.getVideoTracks().forEach(t => { t.enabled = this.camEnabled; });
        const btn = document.getElementById('vcToggleCamBtn');
        if (btn) btn.textContent = 'Camera: ' + (this.camEnabled ? 'ON' : 'OFF');
    },

    toggleMic() {
        if (!this.localStream) { MediAPI.toast('No active microphone stream.', 'error'); return; }
        this.micEnabled = !this.micEnabled;
        this.localStream.getAudioTracks().forEach(t => { t.enabled = this.micEnabled; });
        const btn = document.getElementById('vcToggleMicBtn');
        if (btn) btn.textContent = 'Mic: ' + (this.micEnabled ? 'ON' : 'MUTED');
    },

    toggleSpeaker() {
        const rv = document.getElementById('vcRemoteVideo');
        if (!rv) return;
        this.speakerMuted = !this.speakerMuted;
        rv.muted = this.speakerMuted;
        const btn = document.getElementById('vcToggleSpkBtn');
        if (btn) btn.textContent = 'Speaker: ' + (this.speakerMuted ? 'MUTED' : 'ON');
    },

    ensurePeerConnection() {
        if (this.pc) return this.pc;
        const pc = new RTCPeerConnection({ iceServers: this.iceServers });
        if (this.localStream) {
            this.localStream.getTracks().forEach(t => pc.addTrack(t, this.localStream));
        }
        pc.ontrack = (ev) => {
            const rv = document.getElementById('vcRemoteVideo');
            if (rv && ev.streams && ev.streams[0]) rv.srcObject = ev.streams[0];
        };
        pc.onicecandidate = (ev) => {
            if (ev.candidate && this.roomToken) {
                MediAPI.post(`api/video/${this.appointmentId}/signal`, {
                    roomAccessToken: this.roomToken,
                    type: 'ice',
                    payload: ev.candidate
                }).catch(() => {});
            }
        };
        pc.onconnectionstatechange = () => {
            const badge = document.getElementById('vcNetBadge');
            if (!badge) return;
            const st = pc.connectionState;
            badge.textContent = 'WebRTC: ' + st.toUpperCase();
            badge.className = 'badge ' + (st === 'connected' ? 'badge-green' : (st === 'failed' || st === 'disconnected' ? 'badge-red' : 'badge-amber'));
        };
        if (this.statsTimer) clearInterval(this.statsTimer);
        this.statsTimer = setInterval(async () => {
            const qBadge = document.getElementById('vcQualBadge');
            if (!this.pc || !qBadge) return;
            try {
                const stats = await this.pc.getStats();
                let rttMs = null;
                stats.forEach(r => {
                    if (r.type === 'candidate-pair' && r.state === 'succeeded' && typeof r.currentRoundTripTime === 'number') {
                        rttMs = Math.round(r.currentRoundTripTime * 1000);
                    }
                });
                if (rttMs !== null) {
                    qBadge.textContent = `RTT: ${rttMs}ms`;
                    qBadge.className = 'badge ' + (rttMs < 150 ? 'badge-green' : (rttMs < 350 ? 'badge-amber' : 'badge-red'));
                }
            } catch (_) {}
        }, 3000);
        this.pc = pc;
        return pc;
    },

    async startPeerAsCaller() {
        const pc = this.ensurePeerConnection();
        const offer = await pc.createOffer({ offerToReceiveAudio: true, offerToReceiveVideo: true });
        await pc.setLocalDescription(offer);
        await MediAPI.post(`api/video/${this.appointmentId}/signal`, {
            roomAccessToken: this.roomToken,
            type: 'offer',
            payload: offer
        });
    },

    async reconnectIce() {
        if (this.pc) { try { this.pc.close(); } catch (_) {} this.pc = null; }
        await this.initLocalMedia();
        if (this.viewerRole === 'DOCTOR') {
            await this.startPeerAsCaller();
        }
        MediAPI.toast('Reconnecting WebRTC media session...', 'info');
    },

    startPolling() {
        const tick = async () => {
            if (!this.appointmentId) return;
            const netEl = document.getElementById('vcOnlineTxt');
            if (netEl) netEl.textContent = navigator.onLine !== false ? 'Online' : 'Offline!';
            try {
                const res = await MediAPI.get(`api/video/${this.appointmentId}/state?sinceSeq=${this.lastSeq}`);
                const st = res.data;
                if (st.lastSeq) this.lastSeq = st.lastSeq;

                const stBadge = document.getElementById('vcRoomStateBadge');
                const waitBan = document.getElementById('vcWaitingBanner');
                if (stBadge) stBadge.innerHTML = MediAPI.statusBadge(st.consultationStatus);
                if (waitBan && st.consultationStatus === 'IN_PROGRESS') waitBan.style.display = 'none';
                if (waitBan && this.viewerRole === 'PATIENT' && st.doctorJoined && st.consultationStatus !== 'IN_PROGRESS') {
                    waitBan.textContent = `${st.doctorName} has joined the consultation room and will admit you shortly.`;
                }
                if (waitBan && this.viewerRole === 'DOCTOR' && st.patientInWaitingRoom && st.consultationStatus !== 'IN_PROGRESS') {
                    waitBan.textContent = `${st.patientName} is waiting in the Secure Waiting Room. Click "Admit & Start Call".`;
                }

                if (['COMPLETED', 'CANCELLED', 'EXPIRED', 'FAILED'].includes(st.consultationStatus)) {
                    MediAPI.toast('Video consultation session ended (' + st.consultationStatus + ').', 'info');
                    this.closeModal();
                    return;
                }

                for (const sig of (st.signals || [])) {
                    if (sig.type === 'offer') {
                        const pc = this.ensurePeerConnection();
                        await pc.setRemoteDescription(new RTCSessionDescription(sig.payload));
                        const ans = await pc.createAnswer();
                        await pc.setLocalDescription(ans);
                        await MediAPI.post(`api/video/${this.appointmentId}/signal`, {
                            roomAccessToken: this.roomToken,
                            type: 'answer',
                            payload: ans
                        });
                    } else if (sig.type === 'answer' && this.pc) {
                        await this.pc.setRemoteDescription(new RTCSessionDescription(sig.payload));
                    } else if (sig.type === 'ice' && this.pc) {
                        try { await this.pc.addIceCandidate(new RTCIceCandidate(sig.payload)); } catch (_) {}
                    }
                }
            } catch (_) {}
        };
        tick();
        this.pollTimer = setInterval(tick, 1200);
    }
};
