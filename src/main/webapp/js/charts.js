/**
 * Sleek Vector Chart Suite for MediCare Dashboards
 */
window.MediCharts = {
    renderAdherenceRing(containerId, percentage, size = 112, subLabel = null) {
        const el = document.getElementById(containerId);
        if (!el) return;
        const pct = Math.max(0, Math.min(100, Number(percentage) || 0));
        const r = 41;
        const circ = 2 * Math.PI * r;
        const offset = circ - (pct / 100) * circ;
        const uid = 'ringGrad_' + containerId;

        el.innerHTML = `
            <svg width="${size}" height="${size}" viewBox="0 0 100 100">
                <defs>
                    <linearGradient id="${uid}" x1="0%" y1="0%" x2="100%" y2="100%">
                        <stop offset="0%" stop-color="#0ea5e9"/>
                        <stop offset="55%" stop-color="#14b8a6"/>
                        <stop offset="100%" stop-color="#10b981"/>
                    </linearGradient>
                </defs>
                <circle cx="50" cy="50" r="${r}" fill="none" stroke="#e2e8f0" stroke-width="8.5"/>
                <circle cx="50" cy="50" r="${r}" fill="none" stroke="url(#${uid})" stroke-width="8.5"
                        stroke-linecap="round"
                        stroke-dasharray="${circ.toFixed(2)}"
                        stroke-dashoffset="${offset.toFixed(2)}"
                        transform="rotate(-90 50 50)"/>
                <text x="50" y="${subLabel ? '48' : '56'}" text-anchor="middle" font-family="Plus Jakarta Sans,sans-serif" font-size="21" font-weight="800" fill="#0f172a">${pct}%</text>
                ${subLabel ? `<text x="50" y="64" text-anchor="middle" font-size="9" font-weight="600" fill="#64748b">${MediAPI.esc(subLabel)}</text>` : ''}
            </svg>
        `;
    },

    renderWeeklyLine(containerId, dailyBreakdown = []) {
        const el = document.getElementById(containerId);
        if (!el) return;
        const days = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
        const vals = days.map((_, idx) => {
            if (dailyBreakdown[idx]) {
                const t = Number(dailyBreakdown[idx].taken) || 0;
                const m = Number(dailyBreakdown[idx].missed) || 0;
                return (t + m) > 0 ? Math.round((t * 100) / (t + m)) : 80;
            }
            return 85;
        });

        const w = 380;
        const h = 115;
        const padX = 20;
        const padTop = 14;
        const padBot = 24;
        const chartH = h - padTop - padBot;
        const stepX = (w - padX * 2) / (vals.length - 1);

        const pts = vals.map((v, i) => ({
            x: padX + i * stepX,
            y: padTop + ((100 - v) / 100) * chartH,
            v,
            label: dailyBreakdown[i] ? String(dailyBreakdown[i].date).slice(-5) : days[i]
        }));

        // Smooth cubic path
        let lineD = `M ${pts[0].x.toFixed(1)} ${pts[0].y.toFixed(1)}`;
        for (let i = 0; i < pts.length - 1; i++) {
            const p0 = pts[i];
            const p1 = pts[i + 1];
            const cx = (p0.x + p1.x) / 2;
            lineD += ` C ${cx.toFixed(1)} ${p0.y.toFixed(1)}, ${cx.toFixed(1)} ${p1.y.toFixed(1)}, ${p1.x.toFixed(1)} ${p1.y.toFixed(1)}`;
        }
        const areaD = `${lineD} L ${pts[pts.length - 1].x.toFixed(1)} ${(h - padBot).toFixed(1)} L ${pts[0].x.toFixed(1)} ${(h - padBot).toFixed(1)} Z`;

        el.innerHTML = `
            <svg viewBox="0 0 ${w} ${h}" style="width:100%;height:auto;">
                <defs>
                    <linearGradient id="smoothAreaGrad" x1="0" y1="0" x2="0" y2="1">
                        <stop offset="0%" stop-color="#0ea5e9" stop-opacity="0.28"/>
                        <stop offset="100%" stop-color="#14b8a6" stop-opacity="0.01"/>
                    </linearGradient>
                </defs>
                <line x1="${padX}" y1="${padTop}" x2="${w - padX}" y2="${padTop}" stroke="#f1f5f9" stroke-dasharray="4 4"/>
                <line x1="${padX}" y1="${padTop + chartH / 2}" x2="${w - padX}" y2="${padTop + chartH / 2}" stroke="#f1f5f9" stroke-dasharray="4 4"/>
                <line x1="${padX}" y1="${h - padBot}" x2="${w - padX}" y2="${h - padBot}" stroke="#e2e8f0"/>
                <path d="${areaD}" fill="url(#smoothAreaGrad)"/>
                <path d="${lineD}" fill="none" stroke="#0284c7" stroke-width="2.5" stroke-linecap="round"/>
                ${pts.map((p, i) => `
                    <circle cx="${p.x.toFixed(1)}" cy="${p.y.toFixed(1)}" r="4" fill="#0d9488" stroke="#ffffff" stroke-width="2">
                        <title>${p.label}: ${p.v}% adherence</title>
                    </circle>
                    <text x="${p.x.toFixed(1)}" y="${h - 6}" text-anchor="middle" font-size="10" font-weight="600" fill="#64748b">${days[i]}</text>
                `).join('')}
            </svg>
        `;
    },

    renderDonut(containerId, percentage, label, color = '#0284c7') {
        const el = document.getElementById(containerId);
        if (!el) return;
        const pct = Math.max(0, Math.min(100, Number(percentage) || 0));
        const r = 46;
        const circ = 2 * Math.PI * r;
        const offset = circ - (pct / 100) * circ;

        el.innerHTML = `
            <div style="display:flex;align-items:center;gap:20px;flex-wrap:wrap;">
                <svg width="120" height="120" viewBox="0 0 120 120">
                    <circle cx="60" cy="60" r="${r}" fill="none" stroke="#e2e8f0" stroke-width="11"/>
                    <circle cx="60" cy="60" r="${r}" fill="none" stroke="${color}" stroke-width="11"
                            stroke-linecap="round"
                            stroke-dasharray="${circ.toFixed(2)}"
                            stroke-dashoffset="${offset.toFixed(2)}"
                            transform="rotate(-90 60 60)"/>
                    <text x="60" y="58" text-anchor="middle" font-size="22" font-weight="800" fill="#0f172a">${pct}%</text>
                    <text x="60" y="75" text-anchor="middle" font-size="10" font-weight="600" fill="#64748b">${MediAPI.esc(label)}</text>
                </svg>
                <div style="flex:1;min-width:140px;">
                    <div style="font-size:0.86rem;color:#475569;line-height:1.5;">
                        Calculated directly from logged doses in your MediTrack MySQL schedule.
                    </div>
                </div>
            </div>
        `;
    },

    renderGroupedBars(containerId, items, seriesAKey, seriesBKey, labelKey, legendA, legendB, colorA = '#0284c7', colorB = '#e11d48') {
        const el = document.getElementById(containerId);
        if (!el) return;
        if (!items || items.length === 0) {
            el.innerHTML = MediAPI.emptyState('No chart data yet', 'Records will populate automatically as activity occurs.');
            return;
        }
        const maxVal = Math.max(1, ...items.flatMap(d => [Number(d[seriesAKey]) || 0, Number(d[seriesBKey]) || 0]));
        const width = 520;
        const height = 210;
        const padLeft = 32;
        const padBottom = 34;
        const chartH = height - padBottom - 16;
        const groupW = (width - padLeft - 16) / items.length;
        const barW = Math.min(20, Math.max(8, groupW * 0.3));

        const bars = items.map((d, i) => {
            const valA = Number(d[seriesAKey]) || 0;
            const valB = Number(d[seriesBKey]) || 0;
            const hA = (valA / maxVal) * chartH;
            const hB = (valB / maxVal) * chartH;
            const xBase = padLeft + i * groupW + groupW / 2;
            const lbl = String(d[labelKey]).slice(-5);
            return `
                <rect x="${xBase - barW - 2}" y="${16 + chartH - hA}" width="${barW}" height="${Math.max(2, hA)}" rx="5" fill="${colorA}">
                    <title>${lbl} ${legendA}: ${valA}</title>
                </rect>
                <rect x="${xBase + 2}" y="${16 + chartH - hB}" width="${barW}" height="${Math.max(2, hB)}" rx="5" fill="${colorB}">
                    <title>${lbl} ${legendB}: ${valB}</title>
                </rect>
                <text x="${xBase}" y="${height - 10}" text-anchor="middle" font-size="10" fill="#64748b">${MediAPI.esc(lbl)}</text>
            `;
        }).join('');

        el.innerHTML = `
            <div style="display:flex;gap:16px;font-size:0.78rem;font-weight:600;margin-bottom:8px;">
                <span style="display:inline-flex;align-items:center;gap:6px;"><span style="width:10px;height:10px;border-radius:3px;background:${colorA};"></span>${MediAPI.esc(legendA)}</span>
                <span style="display:inline-flex;align-items:center;gap:6px;"><span style="width:10px;height:10px;border-radius:3px;background:${colorB};"></span>${MediAPI.esc(legendB)}</span>
            </div>
            <svg viewBox="0 0 ${width} ${height}" style="width:100%;height:auto;max-height:220px;">
                <line x1="${padLeft}" y1="${16 + chartH / 2}" x2="${width - 10}" y2="${16 + chartH / 2}" stroke="#f1f5f9" stroke-dasharray="4 4"/>
                <line x1="${padLeft}" y1="${16 + chartH}" x2="${width - 10}" y2="${16 + chartH}" stroke="#cbd5e1" stroke-width="1"/>
                <text x="6" y="22" font-size="10" fill="#94a3b8">${maxVal}</text>
                <text x="6" y="${16 + chartH}" font-size="10" fill="#94a3b8">0</text>
                ${bars}
            </svg>
        `;
    },

    renderSingleBars(containerId, items, valueKey, labelKey, color = '#0d9488') {
        const el = document.getElementById(containerId);
        if (!el) return;
        if (!items || items.length === 0) {
            el.innerHTML = MediAPI.emptyState('No activity recorded', 'Charts update dynamically from MySQL records.');
            return;
        }
        const maxVal = Math.max(1, ...items.map(d => Number(d[valueKey]) || 0));
        const width = 520;
        const height = 200;
        const padLeft = 32;
        const padBottom = 34;
        const chartH = height - padBottom - 16;
        const groupW = (width - padLeft - 16) / items.length;
        const barW = Math.min(28, Math.max(10, groupW * 0.52));

        const bars = items.map((d, i) => {
            const val = Number(d[valueKey]) || 0;
            const h = (val / maxVal) * chartH;
            const x = padLeft + i * groupW + (groupW - barW) / 2;
            const lbl = String(d[labelKey]).slice(-5);
            return `
                <rect x="${x}" y="${16 + chartH - h}" width="${barW}" height="${Math.max(3, h)}" rx="6" fill="${color}">
                    <title>${d[labelKey]}: ${val}</title>
                </rect>
                <text x="${x + barW / 2}" y="${12 + chartH - h}" text-anchor="middle" font-size="10" font-weight="700" fill="#0f172a">${val}</text>
                <text x="${x + barW / 2}" y="${height - 10}" text-anchor="middle" font-size="10" fill="#64748b">${MediAPI.esc(lbl)}</text>
            `;
        }).join('');

        el.innerHTML = `
            <svg viewBox="0 0 ${width} ${height}" style="width:100%;height:auto;max-height:210px;">
                <line x1="${padLeft}" y1="${16 + chartH / 2}" x2="${width - 10}" y2="${16 + chartH / 2}" stroke="#f1f5f9" stroke-dasharray="4 4"/>
                <line x1="${padLeft}" y1="${16 + chartH}" x2="${width - 10}" y2="${16 + chartH}" stroke="#cbd5e1" stroke-width="1"/>
                ${bars}
            </svg>
        `;
    }
};
