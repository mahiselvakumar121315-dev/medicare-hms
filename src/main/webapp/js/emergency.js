/**
 * Module 5: EmergencyConnect – Accurate GPS, Google Places/Routes API Integration & Live Helplines
 * - Explicit Browser Geolocation consent before accessing device GPS
 * - Never persists raw GPS history on the server
 * - Supports live Google Places/Routes API via backend + exact Haversine MySQL fallback & Google Maps Embed/Directions
 */
window.EmergencyModule = {
    currentCoords: null,
    lastData: null,
    selectedHospital: null,

    async render(container, user) {
        this.container = container;
        container.innerHTML = MediAPI.loading('Loading EmergencyConnect 24x7 Hospital Network...');
        await this.fetchAndRender(null, '');
    },

    async fetchAndRender(coords, cityFilter = '', radiusMeters = 10000) {
        const c = this.container;
        try {
            const payload = { radiusMeters };
            if (coords) {
                payload.lat = coords.lat;
                payload.lng = coords.lng;
            }
            if (cityFilter) payload.city = cityFilter;

            const res = await MediAPI.post('api/emergency/nearby', payload);
            const d = res.data || {};
            this.lastData = d;
            const hospitals = d.hospitals || [];
            const helplines = d.helplines || [];
            const ec = d.patientEmergencyContact || null;
            this.selectedHospital = hospitals.length ? hospitals[0] : null;

            const firstLat = this.selectedHospital && this.selectedHospital.latitude ? this.selectedHospital.latitude : 12.9716;
            const firstLng = this.selectedHospital && this.selectedHospital.longitude ? this.selectedHospital.longitude : 77.5946;
            const mapEmbedSrc = `https://maps.google.com/maps?q=${firstLat},${firstLng}&z=13&output=embed`;

            c.innerHTML = `
                <div class="hero-banner" style="background:linear-gradient(135deg,#9f1239 0%,#be123c 45%,#0f172a 100%);">
                    <div>
                        <h1>EmergencyConnect &ndash; GPS &amp; Google Maps Assistance</h1>
                        <p>24x7 trauma hospitals, live GPS proximity calculation, driving ETA, Google Maps navigation, and India national helplines.</p>
                    </div>
                    <div class="hero-banner-actions">
                        <button type="button" class="btn btn-white" id="ecUseGpsBtn">Locate Nearest Hospitals (GPS)</button>
                    </div>
                </div>

                <div class="stats-grid">
                    ${helplines.map(h => `
                        <div class="stat-card" style="border-left:4px solid #e11d48;">
                            <div>
                                <div class="stat-label">${MediAPI.esc(h.label)}</div>
                                <div class="stat-value" style="color:#e11d48;">${MediAPI.esc(h.number)}</div>
                                <div class="stat-sub">Direct helpline dial</div>
                            </div>
                            <a class="btn btn-sm btn-danger" href="tel:${MediAPI.esc(h.number)}">Call ${MediAPI.esc(h.number)}</a>
                        </div>`).join('')}
                </div>

                ${ec ? `
                    <div class="card" style="background:var(--primary-50);border:1.5px solid #38bdf8;">
                        <div class="card-header">
                            <div>
                                <div class="card-title">My MediCare One-ID Emergency Reference (${MediAPI.esc(ec.medicareId || 'Patient')})</div>
                                <div class="card-subtitle">Blood Group: <strong>${MediAPI.esc(ec.bloodGroup || 'N/A')}</strong> &bull; Emergency Contact: <strong>${MediAPI.esc(ec.contactName || 'Not set')}</strong> (${MediAPI.esc(ec.contactPhone || 'Not set')})</div>
                            </div>
                            <button class="btn btn-sm btn-outline" onclick="HealthCardModule.activeTab='edit';AppShell.navigate('healthcard')">Update Contact</button>
                        </div>
                    </div>
                ` : ''}

                <div class="card">
                    <div class="card-header" style="flex-wrap:wrap;gap:10px;">
                        <div>
                            <div class="card-title">GPS Location &amp; Map Controls</div>
                            <div class="card-subtitle" id="ecGpsStatus">
                                ${coords
                                    ? `Live GPS Fix (&plusmn;${Math.round(coords.accuracy || 0)}m): ${coords.lat.toFixed(5)}, ${coords.lng.toFixed(5)} &bull; Source: ${MediAPI.esc(d.providerUsed)}`
                                    : MediAPI.esc(d.notice || 'Click "Locate Nearest Hospitals (GPS)" to detect your coordinates (not stored on server).')}
                            </div>
                        </div>
                        <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center;">
                            <select id="ecRadiusSel" class="input" style="width:125px;">
                                <option value="5000" ${radiusMeters === 5000 ? 'selected' : ''}>5 km radius</option>
                                <option value="10000" ${radiusMeters === 10000 ? 'selected' : ''}>10 km radius</option>
                                <option value="25000" ${radiusMeters === 25000 ? 'selected' : ''}>25 km radius</option>
                            </select>
                            <input type="text" id="ecCityFilter" class="input" style="width:190px;" value="${MediAPI.esc(cityFilter)}" placeholder="City / Hospital filter">
                            <button type="button" class="btn btn-outline btn-sm" id="ecSearchCityBtn">Filter</button>
                        </div>
                    </div>

                    <div class="grid-2" style="gap:16px;align-items:stretch;">
                        <div style="border:1px solid var(--border-light);border-radius:14px;overflow:hidden;min-height:310px;background:var(--bg-subtle);display:flex;flex-direction:column;">
                            <iframe id="ecGoogleMapFrame" title="Hospital Google Map" src="${mapEmbedSrc}" style="border:0;width:100%;flex:1;min-height:270px;" loading="lazy" referrerpolicy="no-referrer-when-downgrade"></iframe>
                            <div id="ecRouteSummaryBar" style="padding:10px 14px;font-size:0.82rem;background:var(--bg-surface);border-top:1px solid var(--border-light);display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap;">
                                <span>Select any hospital below to preview route &amp; Google Maps directions.</span>
                                ${this.selectedHospital ? `<a class="btn btn-sm btn-primary" target="_blank" rel="noopener noreferrer" href="${MediAPI.esc(this.selectedHospital.googleMapsUri)}">Open Google Maps &rarr;</a>` : ''}
                            </div>
                        </div>

                        <div style="border:1px solid var(--border-light);border-radius:14px;padding:12px;background:var(--bg-subtle);display:flex;flex-direction:column;justify-content:space-between;">
                            <div style="font-size:0.82rem;font-weight:700;margin-bottom:6px;">Hospital Proximity Radar (${hospitals.length} facilities)</div>
                            <canvas id="ecRadarCanvas" width="420" height="260" style="width:100%;height:260px;border-radius:10px;background:#0b162c;"></canvas>
                            <div style="font-size:0.74rem;color:var(--text-muted);margin-top:6px;">Privacy Notice: Your GPS coordinates stay inside your active search session and are never persisted as location history.</div>
                        </div>
                    </div>
                </div>

                <div class="card">
                    <div class="card-header">
                        <div>
                            <div class="card-title">Nearest Emergency &amp; Trauma Hospitals (${hospitals.length})</div>
                            <div class="card-subtitle">Ranked by live GPS distance when enabled &bull; Mode: <strong>${MediAPI.esc(d.providerUsed || 'DIRECTORY')}</strong></div>
                        </div>
                    </div>
                    <div id="ecHospList" class="doctor-grid">
                        ${this.renderHospCards(hospitals)}
                    </div>
                </div>
            `;

            this.drawRadarCanvas(coords, hospitals);
            document.getElementById('ecUseGpsBtn').onclick = () => this.requestAccurateGps(cityFilter);
            document.getElementById('ecSearchCityBtn').onclick = () => {
                const q = document.getElementById('ecCityFilter').value.trim();
                const rad = parseInt(document.getElementById('ecRadiusSel').value, 10) || 10000;
                this.fetchAndRender(this.currentCoords, q, rad);
            };
        } catch (err) {
            c.innerHTML = `<div class="card">${MediAPI.emptyState('EmergencyConnect Error', err.message)}</div>`;
        }
    },

    async requestAccurateGps(cityFilter = '') {
        const confirmed = await MediAPI.confirm(
            'GPS Location Permission',
            'EmergencyConnect requests your live browser GPS location once to rank nearby hospitals and calculate Google Maps driving routes. Your coordinates are not stored as history.',
            'Allow Live GPS',
            false
        );
        if (!confirmed) return;

        if (!navigator.geolocation) {
            MediAPI.toast('Browser Geolocation API is unavailable. Use City filter instead.', 'error');
            return;
        }
        const statusEl = document.getElementById('ecGpsStatus');
        if (statusEl) statusEl.textContent = 'Acquiring high-accuracy GPS coordinates...';

        navigator.geolocation.getCurrentPosition(
            async (pos) => {
                this.currentCoords = {
                    lat: pos.coords.latitude,
                    lng: pos.coords.longitude,
                    accuracy: pos.coords.accuracy
                };
                const rad = parseInt((document.getElementById('ecRadiusSel') || {}).value || '10000', 10);
                await this.fetchAndRender(this.currentCoords, cityFilter, rad);
                MediAPI.toast('Accurate GPS coordinates updated.', 'success');
            },
            (err) => {
                let msg = 'Unable to get GPS fix. Use City filter below.';
                if (err.code === 1) msg = 'Location permission denied. Enable location access in your browser or filter by city.';
                else if (err.code === 3) msg = 'GPS request timed out. Try again or filter by city.';
                if (statusEl) statusEl.textContent = msg;
                MediAPI.toast(msg, 'error');
            },
            { enableHighAccuracy: true, timeout: 12000, maximumAge: 0 }
        );
    },

    async previewRoute(lat, lng, name, fallbackUrl) {
        const frame = document.getElementById('ecGoogleMapFrame');
        const bar = document.getElementById('ecRouteSummaryBar');
        if (frame && lat && lng) {
            frame.src = `https://maps.google.com/maps?q=${lat},${lng}&z=15&output=embed`;
        }
        if (this.currentCoords && lat && lng) {
            try {
                const res = await MediAPI.post('api/emergency/route', {
                    originLat: this.currentCoords.lat,
                    originLng: this.currentCoords.lng,
                    destLat: lat,
                    destLng: lng,
                    destName: name
                });
                const r = res.data || {};
                if (bar) {
                    bar.innerHTML = `
                        <span><strong>${MediAPI.esc(name)}</strong>: ${MediAPI.esc(r.routeSummary || '')}</span>
                        <a class="btn btn-sm btn-primary" target="_blank" rel="noopener noreferrer" href="${MediAPI.esc(r.directionsUrl || fallbackUrl)}">Turn-by-Turn Google Maps &rarr;</a>
                    `;
                }
                return;
            } catch (_) {}
        }
        if (bar) {
            bar.innerHTML = `
                <span>Focused on <strong>${MediAPI.esc(name)}</strong> (enable GPS for live ETA)</span>
                <a class="btn btn-sm btn-primary" target="_blank" rel="noopener noreferrer" href="${MediAPI.esc(fallbackUrl)}">Open Google Maps &rarr;</a>
            `;
        }
    },

    drawRadarCanvas(coords, hospitals) {
        const canvas = document.getElementById('ecRadarCanvas');
        if (!canvas || !canvas.getContext) return;
        const ctx = canvas.getContext('2d');
        const w = canvas.width, h = canvas.height;
        const cx = w / 2, cy = h / 2;
        ctx.clearRect(0, 0, w, h);

        // Background concentric rings
        ctx.strokeStyle = 'rgba(56, 189, 248, 0.22)';
        ctx.lineWidth = 1;
        [45, 85, 118].forEach(r => {
            ctx.beginPath(); ctx.arc(cx, cy, r, 0, Math.PI * 2); ctx.stroke();
        });

        // Origin point
        ctx.fillStyle = '#38bdf8';
        ctx.beginPath(); ctx.arc(cx, cy, 6, 0, Math.PI * 2); ctx.fill();
        ctx.fillStyle = '#e0f2fe';
        ctx.font = 'bold 11px Inter, sans-serif';
        ctx.fillText(coords ? 'YOU (GPS)' : 'CENTER', cx + 9, cy + 4);

        const maxKm = Math.max(15, ...hospitals.map(x => x.distanceKm || 10));
        hospitals.slice(0, 6).forEach((hp, idx) => {
            let px, py;
            if (coords && hp.latitude != null && hp.longitude != null) {
                const dLat = (hp.latitude - coords.lat) * 111;
                const dLng = (hp.longitude - coords.lng) * 111 * Math.cos(coords.lat * Math.PI / 180);
                const scale = 105 / maxKm;
                px = Math.max(24, Math.min(w - 24, cx + dLng * scale));
                py = Math.max(24, Math.min(h - 24, cy - dLat * scale));
            } else {
                const angle = (idx / Math.max(1, Math.min(6, hospitals.length))) * Math.PI * 2 - 0.5;
                px = cx + Math.cos(angle) * 78;
                py = cy + Math.sin(angle) * 72;
            }
            ctx.fillStyle = '#f43f5e';
            ctx.beginPath(); ctx.arc(px, py, 6, 0, Math.PI * 2); ctx.fill();
            ctx.fillStyle = '#ffffff';
            ctx.font = '10px Inter, sans-serif';
            const label = hp.hospitalName.split(' ').slice(0, 2).join(' ') + (hp.distanceKm != null ? ` (${hp.distanceKm}km)` : '');
            ctx.fillText(label, Math.min(px + 8, w - 120), py + 3);
        });
    },

    renderHospCards(list) {
        if (!list.length) return MediAPI.emptyState('No hospitals match filter', 'Call 112 / 108 for immediate ambulance dispatch.');
        return list.map(h => `
            <div class="card" style="margin-bottom:0;border-top:4px solid #e11d48;">
                <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:8px;margin-bottom:8px;">
                    <strong>${MediAPI.esc(h.hospitalName)}</strong>
                    <span class="badge badge-green">${h.distanceKm != null ? `${MediAPI.esc(h.distanceKm)} km` : '24x7'}</span>
                </div>
                <div style="font-size:0.82rem;color:var(--text-secondary);margin-bottom:8px;">${MediAPI.esc(h.address)}, <strong>${MediAPI.esc(h.city)}</strong></div>
                <div style="display:flex;gap:6px;flex-wrap:wrap;margin-bottom:10px;">
                    ${h.hasTraumaCenter ? '<span class="badge badge-red">Trauma Care</span>' : ''}
                    ${h.hasBloodBank ? '<span class="badge badge-purple">Blood Bank</span>' : ''}
                    ${h.etaMinutes != null ? `<span class="badge badge-blue">~${MediAPI.esc(h.etaMinutes)} min drive</span>` : ''}
                </div>
                <div style="font-size:0.82rem;display:grid;gap:4px;margin-bottom:10px;">
                    <div>Emergency Desk: <strong>${MediAPI.esc(h.emergencyPhone)}</strong></div>
                    <div>Ambulance: <strong>${MediAPI.esc(h.ambulancePhone)}</strong></div>
                </div>
                <div style="display:flex;gap:8px;flex-wrap:wrap;">
                    <button type="button" class="btn btn-sm btn-outline" onclick="EmergencyModule.previewRoute(${h.latitude || 0}, ${h.longitude || 0}, '${MediAPI.esc(h.hospitalName).replace(/'/g, '')}', '${MediAPI.esc(h.googleMapsUri)}')">Preview Route</button>
                    <a class="btn btn-sm btn-primary" target="_blank" rel="noopener noreferrer" href="${MediAPI.esc(h.googleMapsUri)}">Google Maps &rarr;</a>
                </div>
            </div>
        `).join('');
    }
};
