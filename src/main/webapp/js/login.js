(function () {
    const loginForm = document.getElementById('loginForm');
    const authAlert = document.getElementById('authAlert');

    // Redirect immediately if already authenticated
    fetch('api/auth/me')
        .then(r => r.json())
        .then(res => {
            if (res.success && res.data) {
                window.location.href = 'app.html';
            }
        })
        .catch(() => {});

    // Check backend & MySQL connection status
    fetch('api/health')
        .then(r => r.json())
        .then(res => {
            const dot = document.getElementById('dbStatusDot');
            const txt = document.getElementById('dbStatusText');
            if (res.data && res.data.databaseConnected) {
                dot.className = 'status-dot online';
                txt.textContent = 'Java Backend & MySQL Connected';
            } else {
                dot.className = 'status-dot offline';
                txt.textContent = 'Backend Online • MySQL Disconnected';
            }
        })
        .catch(() => {
            document.getElementById('dbStatusDot').className = 'status-dot offline';
            document.getElementById('dbStatusText').textContent = 'Backend Unreachable';
        });

    function showAlert(el, message, type) {
        el.textContent = message;
        el.className = 'alert-banner ' + (type === 'success' ? 'alert-success' : 'alert-error');
    }

    function clearAlert(el) {
        el.className = 'alert-banner hidden';
        el.textContent = '';
    }

    // Show / Hide Password toggle
    const loginPwd = document.getElementById('loginPassword');
    const toggleLoginPwd = document.getElementById('toggleLoginPwd');
    const eyeIcon = document.getElementById('eyeIcon');

    toggleLoginPwd.addEventListener('click', () => {
        const show = loginPwd.type === 'password';
        loginPwd.type = show ? 'text' : 'password';
        eyeIcon.innerHTML = show
            ? '<path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/>'
            : '<path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94"/><path d="M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19"/><line x1="1" y1="1" x2="23" y2="23"/>';
    });

    const regPwd = document.getElementById('regPassword');
    document.getElementById('toggleRegPwd').addEventListener('click', () => {
        regPwd.type = regPwd.type === 'password' ? 'text' : 'password';
    });

    // Clicking left 4 module cards focuses the login input with helpful prompt
    document.querySelectorAll('.module-glass-card').forEach(card => {
        card.addEventListener('click', () => {
            document.getElementById('loginIdentifier').focus();
            showAlert(authAlert, `Sign in to access ${card.dataset.focusLogin}.`, 'success');
        });
    });

    // 4 Role Tiles ("Login as: Admin / Doctor / Patient / Donor")
    document.querySelectorAll('.role-tile').forEach(tile => {
        tile.addEventListener('click', () => {
            document.querySelectorAll('.role-tile').forEach(t => t.classList.remove('active'));
            tile.classList.add('active');
            document.getElementById('loginIdentifier').value = tile.dataset.user;
            document.getElementById('loginPassword').value = tile.dataset.pass;
            showAlert(authAlert, `${tile.dataset.role} credentials selected. Click Login to continue.`, 'success');
        });
    });

    // Restore remembered username if saved
    const savedUser = localStorage.getItem('medicare_remember_user');
    if (savedUser) {
        document.getElementById('loginIdentifier').value = savedUser;
        document.getElementById('rememberMe').checked = true;
    }

    // Login Submit
    loginForm.addEventListener('submit', async (e) => {
        e.preventDefault();
        clearAlert(authAlert);
        const identifier = document.getElementById('loginIdentifier').value.trim();
        const password = loginPwd.value;
        const rememberMe = document.getElementById('rememberMe').checked;

        if (!identifier || !password) {
            showAlert(authAlert, 'Please enter both Email Address / Username and Password.', 'error');
            return;
        }

        const btn = document.getElementById('loginSubmitBtn');
        const label = btn.querySelector('.login-btn-text');
        btn.disabled = true;
        label.textContent = 'Signing in...';

        try {
            const resp = await fetch('api/auth/login', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ identifier, password, rememberMe })
            });
            const res = await resp.json();
            if (!resp.ok || !res.success) {
                showAlert(authAlert, res.error || 'Authentication failed.', 'error');
                return;
            }
            if (rememberMe) {
                localStorage.setItem('medicare_remember_user', identifier);
            } else {
                localStorage.removeItem('medicare_remember_user');
            }
            showAlert(authAlert, `Welcome, ${res.data.fullName}! Opening ${res.data.role} Dashboard...`, 'success');
            setTimeout(() => {
                window.location.href = 'app.html';
            }, 400);
        } catch (err) {
            showAlert(authAlert, 'Cannot connect to MediCare server.', 'error');
        } finally {
            btn.disabled = false;
            label.textContent = 'Login';
        }
    });

    // Registration Modal
    const registerModal = document.getElementById('registerModal');
    const regAlert = document.getElementById('regAlert');
    const registerForm = document.getElementById('registerForm');

    document.getElementById('openRegisterBtn').addEventListener('click', () => {
        clearAlert(regAlert);
        registerModal.classList.remove('hidden');
    });
    document.getElementById('closeRegisterModal').addEventListener('click', () => {
        registerModal.classList.add('hidden');
    });

    const regSendOtpBtn = document.getElementById('regSendOtpBtn');
    if (regSendOtpBtn) {
        regSendOtpBtn.addEventListener('click', async () => {
            clearAlert(regAlert);
            const phone = document.getElementById('regPhone').value.trim();
            if (!phone) { showAlert(regAlert, 'Enter your phone number first.', 'error'); return; }
            try {
                const resp = await fetch('api/auth/register-otp/send', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ phone })
                });
                const res = await resp.json();
                if (!resp.ok || !res.success) { showAlert(regAlert, res.error || 'Failed to send OTP.', 'error'); return; }
                document.getElementById('regOtpGroup').classList.remove('hidden');
                showAlert(regAlert, res.message || 'Verification OTP dispatched.', 'success');
            } catch (_) {
                showAlert(regAlert, 'Could not reach OTP service.', 'error');
            }
        });
    }

    registerForm.addEventListener('submit', async (e) => {
        e.preventDefault();
        clearAlert(regAlert);

        const role = document.getElementById('regRole').value;
        const bloodGroup = document.getElementById('regBloodGroup').value;
        const fullName = document.getElementById('regFullName').value.trim();
        const username = document.getElementById('regUsername').value.trim();
        const email = document.getElementById('regEmail').value.trim();
        const phone = document.getElementById('regPhone').value.trim();
        const city = document.getElementById('regCity').value.trim();
        const dateOfBirth = document.getElementById('regDob').value;
        const password = regPwd.value;
        const otp = document.getElementById('regOtp') ? document.getElementById('regOtp').value.trim() : '';

        if (!fullName || !username || !email || !phone || !password) {
            showAlert(regAlert, 'Please complete all required registration fields.', 'error');
            return;
        }
        if (password.length < 6) {
            showAlert(regAlert, 'Password must be at least 6 characters long.', 'error');
            return;
        }
        if (role === 'DONOR' && !bloodGroup) {
            showAlert(regAlert, 'Please select your blood group to register as a Blood Donor.', 'error');
            return;
        }

        const btn = document.getElementById('regSubmitBtn');
        btn.disabled = true;

        try {
            const resp = await fetch('api/auth/register', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({
                    role, bloodGroup, fullName, username, email, phone, city, dateOfBirth, password, otp
                })
            });
            const res = await resp.json();
            if (!resp.ok || !res.success) {
                showAlert(regAlert, res.error || 'Registration failed.', 'error');
                return;
            }
            const mcId = res.data && res.data.medicareId ? ` MediCare One-ID: ${res.data.medicareId}.` : '';
            registerModal.classList.add('hidden');
            document.getElementById('loginIdentifier').value = username;
            showAlert(authAlert, `Registration successful!${mcId} Please log in with your new account.`, 'success');
            registerForm.reset();
        } catch (err) {
            showAlert(regAlert, 'Network error during registration.', 'error');
        } finally {
            btn.disabled = false;
        }
    });

    // Forgot Password Modal
    const forgotModal = document.getElementById('forgotModal');
    const forgotAlert = document.getElementById('forgotAlert');
    const step1 = document.getElementById('forgotStep1Form');
    const step2 = document.getElementById('forgotStep2Form');

    document.getElementById('forgotPwdBtn').addEventListener('click', () => {
        forgotModal.classList.remove('hidden');
        clearAlert(forgotAlert);
        step1.classList.remove('hidden');
        step2.classList.add('hidden');
    });

    document.getElementById('closeForgotModal').addEventListener('click', () => {
        forgotModal.classList.add('hidden');
    });

    step1.addEventListener('submit', async (e) => {
        e.preventDefault();
        clearAlert(forgotAlert);
        const identifier = document.getElementById('forgotIdentifier').value.trim();
        try {
            const resp = await fetch('api/auth/forgot-password', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ identifier })
            });
            const res = await resp.json();
            if (!resp.ok || !res.success) {
                showAlert(forgotAlert, res.error || 'Unable to generate code.', 'error');
                return;
            }
            showAlert(forgotAlert, `Verification code: ${res.data.verificationCode} (valid for 15 mins)`, 'success');
            step1.classList.add('hidden');
            step2.classList.remove('hidden');
        } catch (err) {
            showAlert(forgotAlert, 'Server error.', 'error');
        }
    });

    step2.addEventListener('submit', async (e) => {
        e.preventDefault();
        clearAlert(forgotAlert);
        const identifier = document.getElementById('forgotIdentifier').value.trim();
        const code = document.getElementById('resetCode').value.trim();
        const newPassword = document.getElementById('resetNewPwd').value;
        try {
            const resp = await fetch('api/auth/reset-password', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ identifier, code, newPassword })
            });
            const res = await resp.json();
            if (!resp.ok || !res.success) {
                showAlert(forgotAlert, res.error || 'Failed to reset password.', 'error');
                return;
            }
            forgotModal.classList.add('hidden');
            showAlert(authAlert, 'Password reset successfully! Please log in.', 'success');
        } catch (err) {
            showAlert(forgotAlert, 'Server error.', 'error');
        }
    });
})();
