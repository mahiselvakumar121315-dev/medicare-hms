/**
 * Zero-dependency ISO/IEC 18004 QR Code SVG Generator (Byte Mode, Version 4, 33x33, EC Level L)
 * Supports up to 78 ASCII bytes (ideal for cryptographic MCQR-... check-in tokens without PII).
 */
window.MediQR = (function () {
    const EXP = new Uint8Array(512);
    const LOG = new Uint8Array(256);
    (function initGF() {
        let x = 1;
        for (let i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x = (x << 1) ^ (x & 0x80 ? 0x11d : 0);
        }
        for (let i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
    })();

    function gfMul(a, b) {
        if (a === 0 || b === 0) return 0;
        return EXP[LOG[a] + LOG[b]];
    }

    function rsGenPoly(ecCount) {
        let poly = [1];
        for (let i = 0; i < ecCount; i++) {
            const next = new Array(poly.length + 1).fill(0);
            const root = EXP[i];
            for (let j = 0; j < poly.length; j++) {
                next[j] ^= poly[j];
                next[j + 1] ^= gfMul(poly[j], root);
            }
            poly = next;
        }
        return poly;
    }

    function rsEncode(data, ecCount) {
        const gen = rsGenPoly(ecCount);
        const buf = new Uint8Array(data.length + ecCount);
        buf.set(data, 0);
        for (let i = 0; i < data.length; i++) {
            const factor = buf[i];
            if (factor !== 0) {
                for (let j = 0; j < gen.length; j++) {
                    buf[i + j] ^= gfMul(gen[j], factor);
                }
            }
        }
        return buf.slice(data.length);
    }

    function encodeVersion4L(text) {
        const bytes = new TextEncoder().encode(text);
        if (bytes.length > 78) throw new Error('QR payload exceeds 78 bytes');
        // Version 4-L: 80 data codewords, 20 EC codewords (1 block), 100 total codewords
        const bits = [];
        const pushBits = (val, len) => {
            for (let i = len - 1; i >= 0; i--) bits.push((val >> i) & 1);
        };
        pushBits(0b0100, 4); // Byte mode
        pushBits(bytes.length, 8);
        for (const b of bytes) pushBits(b, 8);
        for (let i = 0; i < 4 && bits.length < 80 * 8; i++) bits.push(0);
        while (bits.length % 8 !== 0) bits.push(0);
        const data = new Uint8Array(80);
        for (let i = 0; i < Math.min(80, bits.length / 8); i++) {
            let v = 0;
            for (let b = 0; b < 8; b++) v = (v << 1) | bits[i * 8 + b];
            data[i] = v;
        }
        let padToggle = true;
        for (let i = bits.length / 8; i < 80; i++) {
            data[i] = padToggle ? 0xec : 0x11;
            padToggle = !padToggle;
        }
        const ec = rsEncode(data, 20);
        const allBytes = new Uint8Array(100);
        allBytes.set(data, 0);
        allBytes.set(ec, 80);

        const size = 33;
        const m = Array.from({ length: size }, () => new Int8Array(size).fill(-1));
        const reserved = Array.from({ length: size }, () => new Uint8Array(size));

        const setFunc = (r, c, val) => {
            if (r >= 0 && r < size && c >= 0 && c < size) {
                m[r][c] = val ? 1 : 0;
                reserved[r][c] = 1;
            }
        };

        const placeFinder = (row, col) => {
            for (let dr = -1; dr <= 7; dr++) {
                for (let dc = -1; dc <= 7; dc++) {
                    const r = row + dr, c = col + dc;
                    if (r < 0 || r >= size || c < 0 || c >= size) continue;
                    const inOuter = dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6;
                    const border = dr === 0 || dr === 6 || dc === 0 || dc === 6;
                    const inner = dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4;
                    setFunc(r, c, inOuter && (border || inner));
                }
            }
        };

        const placeAlign = (row, col) => {
            for (let dr = -2; dr <= 2; dr++) {
                for (let dc = -2; dc <= 2; dc++) {
                    const dark = Math.abs(dr) === 2 || Math.abs(dc) === 2 || (dr === 0 && dc === 0);
                    setFunc(row + dr, col + dc, dark);
                }
            }
        };

        placeFinder(0, 0);
        placeFinder(0, size - 7);
        placeFinder(size - 7, 0);
        placeAlign(26, 26); // Version 4 alignment pattern center

        for (let i = 8; i < size - 8; i++) {
            setFunc(6, i, i % 2 === 0);
            setFunc(i, 6, i % 2 === 0);
        }
        setFunc(size - 8, 8, true); // Dark module

        // Reserve format info strips
        for (let i = 0; i < 9; i++) {
            if (!reserved[8][i]) reserved[8][i] = 1;
            if (!reserved[i][8]) reserved[i][8] = 1;
        }
        for (let i = 0; i < 8; i++) {
            reserved[8][size - 1 - i] = 1;
            if (i < 7) reserved[size - 1 - i][8] = 1;
        }

        // Data bits zigzag + Mask 0 ((r + c) % 2 === 0)
        const bitStream = [];
        for (const byte of allBytes) {
            for (let b = 7; b >= 0; b--) bitStream.push((byte >> b) & 1);
        }
        let bitIdx = 0;
        let up = true;
        for (let col = size - 1; col > 0; col -= 2) {
            if (col === 6) col--;
            for (let step = 0; step < size; step++) {
                const row = up ? size - 1 - step : step;
                for (let dc = 0; dc < 2; dc++) {
                    const c = col - dc;
                    if (!reserved[row][c]) {
                        const rawBit = bitIdx < bitStream.length ? bitStream[bitIdx++] : 0;
                        const masked = ((row + c) % 2 === 0) ? (rawBit ^ 1) : rawBit;
                        m[row][c] = masked;
                    }
                }
            }
            up = !up;
        }

        // Format bits for EC Level L (01) + Mask 0 (000) -> 15-bit BCH + XOR 0x5412 = 0x77C4 (111011111000100)
        const fmtBits = 0x77C4;
        for (let i = 0; i < 15; i++) {
            const bit = (fmtBits >> (14 - i)) & 1;
            if (i < 6) m[8][i] = bit;
            else if (i < 8) m[8][i + 1] = bit;
            else m[8][size - 15 + i] = bit;

            if (i < 7) m[size - 1 - i][8] = bit;
            else if (i === 7) m[8][8] = bit;
            else if (i === 8) m[7][8] = bit;
            else m[14 - i][8] = bit;
        }
        return m;
    }

    return {
        toSvg(text, px = 190) {
            try {
                const matrix = encodeVersion4L(String(text || 'MCQR'));
                const n = matrix.length;
                const quiet = 3;
                const total = n + quiet * 2;
                let rects = '';
                for (let r = 0; r < n; r++) {
                    for (let c = 0; c < n; c++) {
                        if (matrix[r][c] === 1) {
                            rects += `<rect x="${c + quiet}" y="${r + quiet}" width="1" height="1" fill="#0b162c"/>`;
                        }
                    }
                }
                return `<svg xmlns="http://www.w3.org/2000/svg" width="${px}" height="${px}" viewBox="0 0 ${total} ${total}" shape-rendering="crispEdges" style="background:#ffffff;border-radius:12px;border:1px solid #cbd5e1;display:block;margin:0 auto;">
                    <rect width="${total}" height="${total}" fill="#ffffff"/>
                    ${rects}
                </svg>`;
            } catch (e) {
                return `<div style="padding:14px;background:#f8fafc;border:1px dashed #94a3b8;border-radius:10px;font-size:0.78rem;">QR Render Fallback: <code>${text}</code></div>`;
            }
        }
    };
})();
