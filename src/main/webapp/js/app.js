/**
 * MediCare App Shell: Session Bootstrapping, Sidebar Routing, Notifications, Profile & Settings
 */
window.AppShell = {
    currentUser: null,
    currentRoute: 'dashboard',

    async init() {
        try {
            const res = await MediAPI.get('api/auth/me');
            this.currentUser = res.data;
        } catch (err) {
            window.location.href = 'index.html';
            return;
        }

        if (window.MediTheme) {
            await MediTheme.syncFromUser(this.currentUser.preferredTheme).catch(() => {});
        }
        this.bindChrome();
        this.updateUserHeader();
        if (window.VoiceAssistantModule) VoiceAssistantModule.init();
        if (window.AiChatbotModule) AiChatbotModule.init();
        await this.refreshNotifications();

        const hashRoute = window.location.hash.replace('#', '');
        const validRoutes = ['dashboard', 'calendar', 'meditrack', 'docslot', 'bloodlink', 'healthcard', 'emergency', 'notifications', 'profile', 'settings'];
        this.navigate(validRoutes.includes(hashRoute) ? hashRoute : 'dashboard');

        // Periodic notification polling every 30s
        setInterval(() => this.refreshNotifications(), 30000);
    },

    bindChrome() {
        const sidebar = document.getElementById('sidebar');
        const backdrop = document.getElementById('mobileBackdrop');

        document.getElementById('sidebarToggleBtn').onclick = () => {
            if (window.innerWidth <= 980) {
                sidebar.classList.toggle('mobile-open');
                backdrop.classList.toggle('active');
            } else {
                sidebar.classList.toggle('collapsed');
            }
        };

        backdrop.onclick = () => {
            sidebar.classList.remove('mobile-open');
            backdrop.classList.remove('active');
        };

        document.querySelectorAll('.nav-item[data-route]').forEach(btn => {
            btn.onclick = () => {
                this.navigate(btn.dataset.route);
                sidebar.classList.remove('mobile-open');
                backdrop.classList.remove('active');
            };
        });

        // Bell dropdown
        const bellBtn = document.getElementById('bellBtn');
        const bellDrop = document.getElementById('bellDropdown');
        const userBtn = document.getElementById('userMenuBtn');
        const userDrop = document.getElementById('userDropdown');

        bellBtn.onclick = (e) => {
            e.stopPropagation();
            userDrop.classList.add('hidden');
            bellDrop.classList.toggle('hidden');
        };

        userBtn.onclick = (e) => {
            e.stopPropagation();
            bellDrop.classList.add('hidden');
            userDrop.classList.toggle('hidden');
        };

        document.addEventListener('click', () => {
            bellDrop.classList.add('hidden');
            userDrop.classList.add('hidden');
        });

        document.getElementById('viewAllNotifBtn').onclick = () => {
            bellDrop.classList.add('hidden');
            this.navigate('notifications');
        };

        document.querySelectorAll('[data-goto]').forEach(btn => {
            btn.onclick = () => {
                userDrop.classList.add('hidden');
                this.navigate(btn.dataset.goto);
            };
        });

        // Global top search bar
        const searchInput = document.getElementById('globalSearchInput');
        const searchBtn = document.getElementById('globalSearchBtn');
        const handleSearch = () => {
            const q = (searchInput.value || '').trim().toLowerCase();
            if (!q) return;
            if (q.includes('med') || q.includes('pill') || q.includes('dose')) {
                this.navigate('meditrack');
            } else if (q.includes('blood') || q.includes('donor') || q.includes('o+') || q.includes('a+')) {
                this.navigate('bloodlink');
            } else if (q.includes('health') || q.includes('record') || q.includes('card') || q.includes('report')) {
                this.navigate('healthcard');
            } else if (q.includes('notif') || q.includes('alert')) {
                this.navigate('notifications');
            } else {
                DocSlotModule.filters.q = searchInput.value.trim();
                DocSlotModule.activeTab = 'discover';
                this.navigate('docslot');
            }
        };
        if (searchBtn) searchBtn.onclick = handleSearch;
        if (searchInput) searchInput.onkeydown = (e) => { if (e.key === 'Enter') handleSearch(); };

        const doLogout = async () => {
            try { await MediAPI.post('api/auth/logout', {}); } catch (_) {}
            window.location.href = 'index.html';
        };
        document.getElementById('sidebarLogoutBtn').onclick = doLogout;
        document.getElementById('topLogoutBtn').onclick = doLogout;
    },

    updateUserHeader() {
        const u = this.currentUser;
        document.getElementById('topUserName').textContent = u.fullName;
        document.getElementById('topUserRole').textContent = u.role;
        document.getElementById('menuUserFull').textContent = u.fullName;
        document.getElementById('menuUserEmail').textContent = u.email;
        const avatar = document.getElementById('topAvatar');
        avatar.textContent = MediAPI.initials(u.fullName);
        avatar.style.background = u.avatarColor || '#0284c7';
    },

    async refreshNotifications() {
        try {
            const res = await MediAPI.get('api/notifications');
            const notifs = res.data.notifications || [];
            const unread = res.data.unreadCount || 0;

            const bellCount = document.getElementById('bellCount');
            const sideBadge = document.getElementById('sidebarNotifBadge');
            [bellCount, sideBadge].forEach(el => {
                el.textContent = unread;
                el.classList.toggle('hidden', unread === 0);
            });

            const listEl = document.getElementById('bellDropdownList');
            if (notifs.length === 0) {
                listEl.innerHTML = '<div style="padding:18px;text-align:center;color:var(--text-muted);font-size:0.84rem;">No alerts yet.</div>';
            } else {
                listEl.innerHTML = notifs.slice(0, 6).map(n => `
                    <div style="padding:10px;border-radius:10px;margin-bottom:4px;background:${n.isRead ? '#fff' : 'var(--primary-50)'};cursor:pointer;" onclick="AppShell.openNotification('${MediAPI.esc(n.referenceModule || 'notifications')}', ${n.notificationId})">
                        <div style="font-size:0.82rem;font-weight:700;color:var(--text-primary);">${MediAPI.esc(n.title)}</div>
                        <div style="font-size:0.76rem;color:var(--text-secondary);">${MediAPI.esc(n.message)}</div>
                    </div>
                `).join('');
            }
        } catch (_) {}
    },

    async openNotification(moduleName, id) {
        try { await MediAPI.put(`api/notifications/${id}/read`, {}); } catch (_) {}
        await this.refreshNotifications();
        document.getElementById('bellDropdown').classList.add('hidden');
        this.navigate(moduleName || 'notifications');
    },

    navigate(route) {
        if (window.DocSlotModule && route !== 'docslot') {
            DocSlotModule.clearTimers();
        }
        if (window.VideoRoomModule && route !== 'docslot') {
            VideoRoomModule.cleanup();
        }
        if (window.ReceptionModule) {
            ReceptionModule.stopCamera();
        }
        this.currentRoute = route;
        window.location.hash = route;

        document.querySelectorAll('.nav-item[data-route]').forEach(btn => {
            btn.classList.toggle('active', btn.dataset.route === route);
        });

        const titles = {
            dashboard: `${this.currentUser.role} Dashboard`,
            calendar: 'Smart Interactive Dashboard Calendar',
            meditrack: 'MediTrack – Medicine Management',
            docslot: 'DocSlot – Doctor Appointments & Video',
            bloodlink: 'BloodLink – Donor Network',
            healthcard: 'HealthCard – Digital Health Records',
            emergency: 'EmergencyConnect – 24x7 Emergency & Trauma',
            notifications: 'Notifications & Alerts',
            profile: 'My Profile',
            settings: 'Account Settings'
        };
        document.getElementById('breadcrumbTitle').textContent = titles[route] || 'Dashboard';

        const container = document.getElementById('pageContent');
        let out;
        switch (route) {
            case 'dashboard':
                out = this.currentUser.role === 'RECEPTIONIST'
                    ? ReceptionModule.render(container, this.currentUser)
                    : DashboardModule.render(container, this.currentUser);
                break;
            case 'calendar':      out = CalendarModule.renderStandalone(container); break;
            case 'meditrack':     out = MediTrackModule.render(container, this.currentUser); break;
            case 'docslot':       out = DocSlotModule.render(container, this.currentUser); break;
            case 'bloodlink':     out = BloodLinkModule.render(container, this.currentUser); break;
            case 'healthcard':    out = HealthCardModule.render(container, this.currentUser); break;
            case 'emergency':     out = EmergencyModule.render(container, this.currentUser); break;
            case 'notifications': out = this.renderNotificationsPage(container); break;
            case 'profile':       out = this.renderProfilePage(container); break;
            case 'settings':      out = this.renderSettingsPage(container); break;
            default:              out = DashboardModule.render(container, this.currentUser);
        }
        return out;
    },

    async renderNotificationsPage(container) {
        container.innerHTML = MediAPI.loading('Loading notifications...');
        try {
            const res = await MediAPI.get('api/notifications');
            const notifs = res.data.notifications || [];
            container.innerHTML = `
                <div class="hero-banner">
                    <div>
                        <h1>Notification Center</h1>
                        <p>Medicine reminders, missed-dose alerts, appointment updates, emergency blood requests, and report uploads.</p>
                    </div>
                    <div class="hero-banner-actions">
                        <button class="btn btn-white" id="markAllReadBtn">Mark All as Read</button>
                    </div>
                </div>
                <div class="card">
                    ${notifs.length === 0 ? MediAPI.emptyState('All caught up!', 'You have no notifications.') : `
                        <div style="display:flex;flex-direction:column;gap:10px;">
                            ${notifs.map(n => `
                                <div style="display:flex;justify-content:space-between;align-items:center;gap:12px;padding:14px 16px;border-radius:12px;border:1px solid var(--border-light);background:${n.isRead ? '#ffffff' : '#f0f9ff'};">
                                    <div>
                                        <div style="display:flex;align-items:center;gap:8px;margin-bottom:4px;">
                                            <span class="badge ${n.type.includes('EMERGENCY') || n.type.includes('MISSED') ? 'badge-red' : 'badge-blue'}">${MediAPI.esc(n.type.replace(/_/g, ' '))}</span>
                                            <strong>${MediAPI.esc(n.title)}</strong>
                                            ${!n.isRead ? '<span class="badge badge-teal">NEW</span>' : ''}
                                        </div>
                                        <div style="font-size:0.86rem;color:var(--text-secondary);">${MediAPI.esc(n.message)}</div>
                                        <div style="font-size:0.75rem;color:var(--text-muted);margin-top:4px;">${MediAPI.esc(n.createdAt)}</div>
                                    </div>
                                    <div style="display:flex;gap:8px;white-space:nowrap;">
                                        ${n.referenceModule ? `<button class="btn btn-sm btn-outline" onclick="AppShell.openNotification('${MediAPI.esc(n.referenceModule)}', ${n.notificationId})">Open</button>` : ''}
                                        ${!n.isRead ? `<button class="btn btn-sm btn-primary" onclick="AppShell.markOneRead(${n.notificationId})">Mark Read</button>` : ''}
                                    </div>
                                </div>
                            `).join('')}
                        </div>
                    `}
                </div>
            `;
            document.getElementById('markAllReadBtn').onclick = async () => {
                await MediAPI.put('api/notifications/read-all', {});
                MediAPI.toast('All notifications marked as read.', 'success');
                await this.refreshNotifications();
                this.renderNotificationsPage(container);
            };
        } catch (err) {
            container.innerHTML = `<div class="card">${MediAPI.emptyState('Error', err.message)}</div>`;
        }
    },

    async markOneRead(id) {
        await MediAPI.put(`api/notifications/${id}/read`, {});
        await this.refreshNotifications();
        this.renderNotificationsPage(document.getElementById('pageContent'));
    },

    renderProfilePage(container) {
        const u = this.currentUser;
        container.innerHTML = `
            <div class="hero-banner">
                <div><h1>My Profile</h1><p>Account identity &amp; role details (${MediAPI.esc(u.role)})</p></div>
            </div>
            <div class="card" style="max-width:680px;">
                <div class="card-header"><div class="card-title">Personal Account Information</div></div>
                <form id="profileBasicForm" style="display:flex;flex-direction:column;gap:14px;">
                    <div class="form-grid">
                        <div><label class="field-label">Full Name *</label><input class="input" id="profFullName" value="${MediAPI.esc(u.fullName)}" required></div>
                        <div><label class="field-label">Phone *</label><input class="input" id="profPhone" value="${MediAPI.esc(u.phone)}" required></div>
                        <div><label class="field-label">Username</label><input class="input" value="${MediAPI.esc(u.username)}" disabled></div>
                        <div><label class="field-label">Email</label><input class="input" value="${MediAPI.esc(u.email)}" disabled></div>
                        ${u.medicareId ? `<div><label class="field-label">MediCare One-ID</label><input class="input" value="${MediAPI.esc(u.medicareId)}" disabled></div>` : ''}
                    </div>
                    <div>
                        <button type="submit" class="btn btn-primary">Save Profile Changes</button>
                        ${u.role === 'PATIENT' ? `<button type="button" class="btn btn-outline" onclick="HealthCardModule.activeTab='edit';AppShell.navigate('healthcard')">Edit Medical HealthCard Details</button>` : ''}
                    </div>
                </form>
            </div>
        `;
        document.getElementById('profileBasicForm').onsubmit = async (e) => {
            e.preventDefault();
            try {
                const res = await MediAPI.put('api/auth/profile', {
                    fullName: document.getElementById('profFullName').value.trim(),
                    phone: document.getElementById('profPhone').value.trim()
                });
                this.currentUser = res.data;
                this.updateUserHeader();
                MediAPI.toast('Profile updated successfully.', 'success');
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };
    },

    renderSettingsPage(container) {
        container.innerHTML = `
            <div class="hero-banner">
                <div><h1>Account &amp; Security Settings</h1><p>Update your password and review active session security.</p></div>
            </div>
            <div class="grid-2">
                <div class="card">
                    <div class="card-header"><div class="card-title">Appearance Theme &amp; Change Password</div></div>
                    <div style="margin-bottom:16px;padding:12px;border-radius:12px;border:1px solid var(--border-light);background:var(--bg-subtle);display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap;">
                        <div>
                            <strong style="font-size:0.86rem;">Global Theme Mode</strong>
                            <div style="font-size:0.76rem;color:var(--text-secondary);">Persisted per user across all MediCare modules</div>
                        </div>
                        <select class="input mc-theme-select" id="settingsThemeSelect" style="width:155px;" onchange="MediTheme.setMode(this.value, true)">
                            <option value="LIGHT">Light Mode</option>
                            <option value="DARK">Dark Mode</option>
                            <option value="SYSTEM">Follow System</option>
                        </select>
                    </div>
                    <form id="changePwdForm" style="display:flex;flex-direction:column;gap:12px;">
                        <div><label class="field-label">Current Password</label><input type="password" class="input" id="curPwd" required></div>
                        <div><label class="field-label">New Password (min 6 characters)</label><input type="password" class="input" id="newPwd" required></div>
                        <div><label class="field-label">Confirm New Password</label><input type="password" class="input" id="confPwd" required></div>
                        <button type="submit" class="btn btn-primary">Update Password</button>
                    </form>
                </div>
                <div class="card">
                    <div class="card-header"><div class="card-title">Security &amp; Compliance Summary</div></div>
                    <ul style="padding-left:18px;font-size:0.88rem;color:var(--text-secondary);display:grid;gap:8px;">
                        <li>Passwords hashed with <strong>PBKDF2WithHmacSHA256</strong> (65,536 iterations + random 128-bit salt).</li>
                        <li>HTTP-only session cookies with automatic inactivity expiration.</li>
                        <li>SQL injection prevented across all modules via JDBC PreparedStatements.</li>
                        <li>Patient HealthCard records protected by explicit Doctor authorization controls.</li>
                        <li>BloodLink donor contact information hidden without explicit donor consent.</li>
                    </ul>
                </div>
            </div>
        `;
        document.getElementById('changePwdForm').onsubmit = async (e) => {
            e.preventDefault();
            const currentPassword = document.getElementById('curPwd').value;
            const newPassword = document.getElementById('newPwd').value;
            const conf = document.getElementById('confPwd').value;
            if (newPassword !== conf) {
                MediAPI.toast('New passwords do not match.', 'error');
                return;
            }
            try {
                await MediAPI.post('api/auth/change-password', { currentPassword, newPassword });
                e.target.reset();
                MediAPI.toast('Password changed successfully!', 'success');
            } catch (err) {
                MediAPI.toast(err.message, 'error');
            }
        };
    }
};

document.addEventListener('DOMContentLoaded', () => AppShell.init());
