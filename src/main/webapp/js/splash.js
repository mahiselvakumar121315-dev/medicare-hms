/**
 * MediCare Cinematic Splash Screen Sequence Controller
 * Sequence:
 *   0.0s - Full-screen hospital background + particles
 *   0.4s - Glass heart + animated ECG heartbeat line
 *   0.8s..3.6s - Sequential letter-by-letter reveal: M -> e -> d -> i -> C -> a -> r -> e
 *   4.0s - Electric-blue light sweep + heart pulse + cyan reflection
 *   4.4s - Tagline "Your Health, Our Priority."
 *   5.6s - Smooth dissolve transition to Login page (auto, once per session)
 */
(function () {
    const SESSION_KEY = 'medicare_splash_seen';
    const splashEl = document.getElementById('splashScreen');
    if (!splashEl) return;

    const params = new URLSearchParams(window.location.search);
    const forceReplay = params.get('replaySplash') === '1';

    function finishSplashImmediate() {
        splashEl.classList.add('splash-hidden');
        document.body.classList.remove('splash-active');
        document.body.classList.add('login-revealing');
    }

    // Play only once per browser session (unless explicitly replayed via ?replaySplash=1)
    if (!forceReplay && sessionStorage.getItem(SESSION_KEY) === '1') {
        finishSplashImmediate();
        return;
    }

    document.body.classList.add('splash-active');

    // Populate subtle floating bokeh particles
    const particleLayer = document.getElementById('splashParticles');
    if (particleLayer) {
        const specs = [
            { x: 12, y: 74, s: 5, d: 6.5, del: 0 },
            { x: 24, y: 82, s: 7, d: 7.2, del: 0.6 },
            { x: 38, y: 70, s: 4, d: 5.8, del: 1.2 },
            { x: 52, y: 85, s: 6, d: 6.8, del: 0.3 },
            { x: 66, y: 76, s: 5, d: 6.0, del: 0.9 },
            { x: 78, y: 80, s: 8, d: 7.5, del: 0.4 },
            { x: 88, y: 68, s: 4, d: 5.5, del: 1.1 },
            { x: 30, y: 30, s: 4, d: 7.0, del: 0.2 },
            { x: 72, y: 26, s: 5, d: 6.4, del: 0.8 },
            { x: 16, y: 42, s: 6, d: 7.8, del: 0.5 }
        ];
        specs.forEach(p => {
            const dot = document.createElement('span');
            dot.className = 'splash-particle';
            dot.style.left = p.x + '%';
            dot.style.top = p.y + '%';
            dot.style.width = p.s + 'px';
            dot.style.height = p.s + 'px';
            dot.style.animationDuration = p.d + 's';
            dot.style.animationDelay = p.del + 's';
            particleLayer.appendChild(dot);
        });
    }

    const heartWrap = document.getElementById('splashHeart');
    const wordmarkBox = document.getElementById('splashWordmarkBox');
    const dividerWrap = document.getElementById('splashDivider');
    const floorGlow = document.getElementById('splashFloorGlow');
    const taglineEl = document.getElementById('splashTagline');
    const letters = Array.from(document.querySelectorAll('#splashWordmark .sp-letter'));

    let transitioned = false;
    function transitionToLogin() {
        if (transitioned) return;
        transitioned = true;
        sessionStorage.setItem(SESSION_KEY, '1');

        document.body.classList.remove('splash-active');
        document.body.classList.add('login-revealing');
        splashEl.classList.add('splash-exit');

        setTimeout(() => {
            splashEl.classList.add('splash-hidden');
        }, 820);
    }

    // 0.4s: Medical heart logo + ECG line draw
    setTimeout(() => {
        if (heartWrap) heartWrap.classList.add('is-visible');
    }, 400);

    // 0.8s..3.6s: Sequential letter-by-letter reveal (400ms each)
    // M (800ms), e (1200ms), d (1600ms), i (2000ms), C (2400ms), a (2800ms), r (3200ms), e (3600ms)
    letters.forEach((span, index) => {
        const delayMs = 800 + index * 400;
        setTimeout(() => {
            span.classList.add('is-revealed');
        }, delayMs);
    });

    // 4.0s: Electric-blue light sweep + heart beat pulse + divider & reflection
    setTimeout(() => {
        if (wordmarkBox) wordmarkBox.classList.add('sweep-active');
        if (heartWrap) heartWrap.classList.add('is-pulsing');
        if (dividerWrap) dividerWrap.classList.add('is-visible');
        if (floorGlow) floorGlow.classList.add('is-visible');
    }, 4000);

    // 4.4s: Tagline reveal ("Your Health, Our Priority.")
    setTimeout(() => {
        if (taglineEl) taglineEl.classList.add('is-visible');
    }, 4400);

    // 5.6s (~1.2s finishing hold after tagline): Smooth automatic dissolve to Login page
    setTimeout(transitionToLogin, 5600);

    // Failsafe guard: never let splash block login under any circumstance
    setTimeout(transitionToLogin, 7500);
})();
