(function (window) {
  const SESSION_IDLE_LIMIT_MS = 10 * 60 * 1000;
  const ACTIVITY_HEARTBEAT_INTERVAL_MS = 60 * 1000;
  const SESSION_ACTIVITY_STORAGE_KEY = 'cinema:last-user-activity';

  const LoadingState = {
    template: '<div class="loading">Loading…</div>'
  };

  const ErrorState = {
    template: '<div class="error-state">{{ message }}</div>',
    props: ['message']
  };

  // Global auth state for the SPA (member vs employee vs anonymous).
  const authStore = Vue.reactive({
    loaded: false,
    authenticated: false, // backward-compat: "is MEMBER"
    username: null,
    member: false,
    employee: false,
    roles: []
  });

  async function refreshMemberAuth() {
    try {
      const res = await fetch('/api/auth/member', { credentials: 'same-origin' });
      const json = res.ok ? await res.json() : null;
      authStore.loaded = true;
      authStore.authenticated = !!(json && json.authenticated);
      authStore.username = json && typeof json.username === 'string' ? json.username : null;
      authStore.member = !!(json && json.member);
      authStore.employee = !!(json && json.employee);
      authStore.roles = Array.isArray(json && json.roles) ? json.roles : [];
      return json;
    } catch (_) {
      authStore.loaded = true;
      authStore.authenticated = false;
      authStore.username = null;
      authStore.member = false;
      authStore.employee = false;
      authStore.roles = [];
      return null;
    }
  }

  function currentSpaPath() {
    return window.location.pathname + window.location.search + window.location.hash;
  }

  const bookingWindowStore = Vue.reactive({
    loaded: false,
    bookingOpen: true,
    warning: false,
    now: null,
    openTime: '07:00',
    closeTime: '22:45',
    message: ''
  });

  async function refreshBookingWindow() {
    try {
      const res = await fetch('/api/movies/booking-window', { credentials: 'omit' });
      if (!res.ok) throw new Error('booking-window-api-failed');
      const json = await res.json();
      bookingWindowStore.loaded = true;
      bookingWindowStore.bookingOpen = !!(json && json.bookingOpen);
      bookingWindowStore.warning = !!(json && json.warning);
      bookingWindowStore.now = json && typeof json.now === 'string' ? json.now : null;
      bookingWindowStore.openTime = json && typeof json.openTime === 'string' ? json.openTime : '07:00';
      bookingWindowStore.closeTime = json && typeof json.closeTime === 'string' ? json.closeTime : '22:45';
      bookingWindowStore.message = json && typeof json.message === 'string' ? json.message : '';
      return json;
    } catch (_) {
      if (!bookingWindowStore.loaded) {
        bookingWindowStore.loaded = true;
        bookingWindowStore.bookingOpen = true;
        bookingWindowStore.warning = false;
        bookingWindowStore.message = '';
      }
      return null;
    }
  }

  const BookingWindowBanner = {
    data() {
      return { timerId: null };
    },
    template: `
      <div v-if="visible" class="booking-banner" :class="bannerClass">
        <strong class="booking-banner-title">{{ bannerTitle }}</strong>
        <span>{{ bannerMessage }}</span>
      </div>
    `,
    computed: {
      window() { return bookingWindowStore; },
      visible() {
        if (!this.window.loaded) return false;
        return this.window.warning || !this.window.bookingOpen;
      },
      bannerClass() {
        return this.window.warning ? 'warning' : 'closed';
      },
      bannerTitle() {
        return this.window.warning ? '訂票提醒：' : '訂票狀態：';
      },
      bannerMessage() {
        if (this.window.message) return this.window.message;
        if (this.window.warning) {
          return `22:45 將強制停止訂票，請儘速完成付款。`;
        }
        return `目前非訂票時段（每日 ${this.window.openTime} - ${this.window.closeTime}）。`;
      }
    },
    async mounted() {
      await refreshBookingWindow();
      this.timerId = setInterval(() => {
        refreshBookingWindow();
      }, 30000);
    },
    unmounted() {
      if (this.timerId) {
        clearInterval(this.timerId);
        this.timerId = null;
      }
    }
  };

  const GlobalAuthWidget = {
    data() {
      return {
        actionError: null,
        memberMenuOpen: false,
        employeeMenuOpen: false,
        showRegisterModal: false,
        registerSubmitting: false,
        registerError: null,
        registerSuccess: null,
        registerForm: {
          nickname: '',
          password: '',
          confirmPassword: ''
        },
        onDocumentClick: null,
        onEscapeKey: null,
        activityHandler: null,
        storageActivityHandler: null,
        activityTimerId: null,
        lastActivityHeartbeatAt: 0,
        lastSharedActivityWriteAt: 0,
        inactivityTriggered: false
      };
    },
    template: `
      <div>
        <header class="site-utility-bar">
          <a class="site-brand-link" href="/">很好睡電影院</a>
          <nav class="floating-buttons" aria-label="帳號與後台入口">
            <div class="floating-dropdown">
              <button
                type="button"
                class="floating-button menu-trigger"
                :aria-expanded="memberMenuOpen ? 'true' : 'false'"
                aria-label="會員專區選單"
                @click.stop="toggleMemberMenu"
              >
                {{ memberTriggerLabel }}
              </button>
              <div v-if="memberMenuOpen" class="floating-menu">
                <a class="floating-menu-item" :href="memberEntryHref">{{ memberMenuLinkLabel }}</a>
                <button
                  v-if="!auth.member"
                  type="button"
                  class="floating-menu-item"
                  @click="openRegisterModal"
                >
                  申請會員
                </button>
                <button
                  v-if="auth.member"
                  type="button"
                  class="floating-menu-item"
                  @click="logoutMember"
                >
                  登出會員
                </button>
              </div>
            </div>

            <div class="floating-dropdown">
              <button
                type="button"
                class="floating-button menu-trigger"
                :aria-expanded="employeeMenuOpen ? 'true' : 'false'"
                aria-label="員工專區選單"
                @click.stop="toggleEmployeeMenu"
              >
                {{ employeeTriggerLabel }}
              </button>
              <div v-if="employeeMenuOpen" class="floating-menu">
                <a class="floating-menu-item" :href="employeeEntryHref">{{ employeeMenuLinkLabel }}</a>
                <button
                  v-if="auth.employee"
                  type="button"
                  class="floating-menu-item"
                  @click="logoutEmployee"
                >
                  登出員工
                </button>
              </div>
            </div>

            <span v-if="actionError" class="auth-hint auth-hint-error" role="alert" aria-live="assertive">{{ actionError }}</span>
          </nav>
        </header>

        <div v-if="showRegisterModal" class="auth-modal-mask">
          <div class="auth-modal" role="dialog" aria-modal="true" aria-label="加入會員">
            <div class="auth-modal-head">
              <h3>加入會員</h3>
              <button type="button" class="auth-modal-close" @click="closeRegisterModal" aria-label="關閉">×</button>
            </div>
            <p class="auth-modal-subtitle">註冊後可使用會員專區、訂單紀錄與點數功能。</p>

            <form class="auth-register-form" @submit.prevent="submitRegister">
              <label>
                帳號
                <input v-model.trim="registerForm.nickname" type="text" maxlength="100" pattern="[A-Za-z0-9]+" autocomplete="username" placeholder="例如：newmember" required>
                <small class="auth-field-help">僅限英文與數字（不可使用中文或符號）</small>
              </label>
              <label>
                密碼
                <input v-model="registerForm.password" type="password" minlength="6" maxlength="100" autocomplete="new-password" placeholder="請輸入密碼" required>
                <small class="auth-field-help">至少 6 碼，需同時包含英文與數字</small>
              </label>
              <label>
                確認密碼
                <input v-model="registerForm.confirmPassword" type="password" minlength="6" maxlength="100" autocomplete="new-password" placeholder="再次輸入密碼" required>
              </label>

              <div v-if="registerError" class="auth-modal-message error" role="alert" aria-live="assertive">{{ registerError }}</div>
              <div v-if="registerSuccess" class="auth-modal-message success" role="status" aria-live="polite">{{ registerSuccess }}</div>

              <div class="auth-register-actions">
                <button type="submit" class="floating-button register submit" :disabled="registerSubmitting">
                  {{ registerSubmitting ? '註冊中…' : '建立會員' }}
                </button>
                <a class="floating-button login" :href="memberLoginHref">前往會員登入</a>
              </div>
            </form>
          </div>
        </div>
      </div>
    `,
    computed: {
      auth() { return authStore; },
      defaultReturnTo() {
        // If the user is currently in a checkout-related flow, return to the same SPA route.
        // Otherwise, default to the server-rendered member page so users see "member-only" content after login.
        const path = window.location && window.location.pathname ? window.location.pathname : '/';
        if (path.startsWith('/checkout/') || path.startsWith('/movies/')) {
          return currentSpaPath();
        }
        if (path.startsWith('/orders')) {
          return currentSpaPath();
        }
        if (path.startsWith('/member/orders')) {
          return '/member/orders';
        }
        return '/member';
      },
      memberLoginHref() {
        return `/member/login?returnTo=${encodeURIComponent(this.defaultReturnTo)}`;
      },
      memberEntryHref() {
        return this.auth.member ? '/member' : this.memberLoginHref;
      },
      memberTriggerLabel() {
        if (!this.auth.loaded) return '會員專區';
        return this.auth.member ? `會員專區（${this.auth.username || '已登入'}）` : '會員專區';
      },
      memberMenuLinkLabel() {
        if (!this.auth.loaded) return '會員登入';
        return this.auth.member ? '前往會員專區' : '會員登入';
      },
      employeeEntryHref() {
        return this.auth.employee ? '/employee' : '/employee/login';
      },
      employeeTriggerLabel() {
        if (!this.auth.loaded) return '員工專區';
        return this.auth.employee ? `員工專區（${this.auth.username || '已登入'}）` : '員工專區';
      },
      employeeMenuLinkLabel() {
        if (!this.auth.loaded) return '員工登入';
        return this.auth.employee ? '前往員工專區' : '員工登入';
      }
    },
    methods: {
      closeMenus() {
        this.memberMenuOpen = false;
        this.employeeMenuOpen = false;
      },
      toggleMemberMenu() {
        this.memberMenuOpen = !this.memberMenuOpen;
        if (this.memberMenuOpen) {
          this.employeeMenuOpen = false;
        }
      },
      toggleEmployeeMenu() {
        this.employeeMenuOpen = !this.employeeMenuOpen;
        if (this.employeeMenuOpen) {
          this.memberMenuOpen = false;
        }
      },
      handleOutsideClick(event) {
        if (!this.$el) return;
        if (!this.$el.contains(event.target)) {
          this.closeMenus();
        }
      },
      handleEscape(event) {
        if (event && event.key === 'Escape') {
          this.closeMenus();
          if (this.showRegisterModal) {
            this.closeRegisterModal();
          }
        }
      },
      openRegisterModal() {
        this.closeMenus();
        this.showRegisterModal = true;
        this.registerError = null;
        this.registerSuccess = null;
        document.body.classList.add('auth-modal-open');
      },
      closeRegisterModal() {
        this.showRegisterModal = false;
        this.registerSubmitting = false;
        this.registerError = null;
        this.registerSuccess = null;
        this.registerForm.password = '';
        this.registerForm.confirmPassword = '';
        document.body.classList.remove('auth-modal-open');
      },
      getCookie(name) {
        const target = name + '=';
        const parts = document.cookie ? document.cookie.split(';') : [];
        for (let i = 0; i < parts.length; i++) {
          const part = parts[i].trim();
          if (part.startsWith(target)) return decodeURIComponent(part.substring(target.length));
        }
        return null;
      },
      async ensureCsrfCookie() {
        let token = null;
        try {
          const res = await fetch('/api/csrf', {
            method: 'GET',
            credentials: 'same-origin',
            cache: 'no-store'
          });
          if (res.ok) {
            const data = await res.json();
            token = data && typeof data.token === 'string' ? data.token : null;
            if (token && !this.getCookie('XSRF-TOKEN')) {
              document.cookie = `XSRF-TOKEN=${encodeURIComponent(token)}; path=/; SameSite=Lax`;
            }
          }
        } catch (_) {}
        return token || this.getCookie('XSRF-TOKEN');
      },
      async readApiErrorMessage(response, fallbackMessage) {
        let message = fallbackMessage;
        try {
          const contentType = (response.headers && response.headers.get('content-type')) || '';
          if (contentType.includes('application/json')) {
            const data = await response.json();
            const code = data && typeof data.code === 'string' ? data.code.trim().toUpperCase() : '';
            if (code === 'CSRF_MISSING' || code === 'CSRF_INVALID' || code === 'CSRF_FAILED') {
              return 'CSRF token 無效或已過期，請重新整理後再試。';
            }
            if (data && typeof data.message === 'string' && data.message.trim()) {
              return data.message.trim();
            }
            const fields = data && data.details && data.details.fields;
            if (fields && typeof fields === 'object') {
              const firstKey = Object.keys(fields)[0];
              if (firstKey && fields[firstKey]) {
                return String(fields[firstKey]);
              }
            }
            return message;
          }
          const text = await response.text();
          if (text && text.trim() && !/<!doctype html/i.test(text)) {
            return text.trim().slice(0, 300);
          }
        } catch (_) {}
        return message;
      },
      async submitRegister() {
        if (this.registerSubmitting) return;
        this.registerError = null;
        this.registerSuccess = null;

        const nickname = (this.registerForm.nickname || '').trim();
        const password = this.registerForm.password || '';
        const confirmPassword = this.registerForm.confirmPassword || '';
        if (!nickname) {
          this.registerError = '請輸入帳號。';
          return;
        }
        if (!/^[A-Za-z0-9]+$/.test(nickname)) {
          this.registerError = '帳號只能使用英文與數字。';
          return;
        }
        if (!password) {
          this.registerError = '請輸入密碼。';
          return;
        }
        if (password.length < 6) {
          this.registerError = '密碼長度至少 6 碼。';
          return;
        }
        if (/\\s/.test(password)) {
          this.registerError = '密碼不可包含空白字元。';
          return;
        }
        if (!/[A-Za-z]/.test(password) || !/\\d/.test(password)) {
          this.registerError = '密碼需同時包含英文與數字。';
          return;
        }
        if (password !== confirmPassword) {
          this.registerError = '兩次輸入的密碼不一致。';
          return;
        }

        this.registerSubmitting = true;
        try {
          let xsrf = await this.ensureCsrfCookie();

          const doRegister = async (token) => {
            return fetch('/api/auth/member/register', {
              method: 'POST',
              credentials: 'same-origin',
              headers: {
                'Content-Type': 'application/json',
                ...(token ? { 'X-XSRF-TOKEN': token } : {})
              },
              body: JSON.stringify({ nickname, password })
            });
          };

          let res = await doRegister(xsrf);
          if (res.status === 403) {
            xsrf = await this.ensureCsrfCookie();
            res = await doRegister(xsrf);
          }

          if (!res.ok) {
            let message = await this.readApiErrorMessage(res, '註冊失敗，請稍後再試。');
            if (res.status === 403 && (!message || message === 'Forbidden')) {
              message = 'CSRF token 無效或已過期，請重新整理頁面後再試。';
            }
            this.registerError = message;
            return;
          }

          this.registerSuccess = '註冊成功，請使用新帳號登入會員。';
          this.registerForm.password = '';
          this.registerForm.confirmPassword = '';
        } catch (err) {
          this.registerError = (err && err.message) ? err.message : '註冊失敗，請稍後再試。';
        } finally {
          this.registerSubmitting = false;
        }
      },
      async logoutMember() {
        this.closeMenus();
        this.actionError = null;
        try {
          let xsrf = await this.ensureCsrfCookie();
          if (!xsrf) xsrf = this.getCookie('XSRF-TOKEN');
          const doLogout = async (token) => {
            return fetch('/member/logout', {
              method: 'POST',
              credentials: 'same-origin',
              headers: { ...(token ? { 'X-XSRF-TOKEN': token } : {}) }
            });
          };
          let res = await doLogout(xsrf);
          if (res.status === 403) {
            xsrf = await this.ensureCsrfCookie();
            if (!xsrf) xsrf = this.getCookie('XSRF-TOKEN');
            res = await doLogout(xsrf);
          }
          if (!res.ok && res.status !== 302) {
            let message = await this.readApiErrorMessage(res, `登出失敗（${res.status}）`);
            if (res.status === 403) {
              message = '會員登出失敗：CSRF token 無效或已過期，請重新整理後再試。';
            }
            this.actionError = message;
            return;
          }
        } catch (_) {
          this.actionError = '登出失敗，請稍後再試。';
          return;
        }
        await refreshMemberAuth();
        window.location.href = '/';
      },
      async logoutEmployee() {
        this.closeMenus();
        this.actionError = null;
        try {
          let xsrf = await this.ensureCsrfCookie();
          if (!xsrf) xsrf = this.getCookie('XSRF-TOKEN');
          const doLogout = async (token) => {
            return fetch('/employee/logout', {
              method: 'POST',
              credentials: 'same-origin',
              headers: { ...(token ? { 'X-XSRF-TOKEN': token } : {}) }
            });
          };
          let res = await doLogout(xsrf);
          if (res.status === 403) {
            xsrf = await this.ensureCsrfCookie();
            if (!xsrf) xsrf = this.getCookie('XSRF-TOKEN');
            res = await doLogout(xsrf);
          }
          if (!res.ok && res.status !== 302) {
            let message = await this.readApiErrorMessage(res, `員工登出失敗（${res.status}）`);
            if (res.status === 403) {
              message = '員工登出失敗：CSRF token 無效或已過期，請重新整理後再試。';
            }
            this.actionError = message;
            return;
          }
        } catch (_) {
          this.actionError = '員工登出失敗，請稍後再試。';
          return;
        }
        await refreshMemberAuth();
        window.location.href = '/';
      },
      startActivityTracking() {
        if (!this.auth.member && !this.auth.employee) return;
        this.inactivityTriggered = false;
        this.activityHandler = () => {
          if (this.inactivityTriggered) return;
          this.recordSharedActivity();
          this.resetActivityTimer();
          this.sendActivityHeartbeat();
        };
        this.storageActivityHandler = (event) => {
          if (event && event.key === SESSION_ACTIVITY_STORAGE_KEY) this.resetActivityTimer();
        };
        ['pointerdown', 'keydown', 'scroll', 'touchstart'].forEach((eventName) => {
          document.addEventListener(eventName, this.activityHandler, { passive: true });
        });
        window.addEventListener('storage', this.storageActivityHandler);
        this.recordSharedActivity(true);
        this.resetActivityTimer();
        this.sendActivityHeartbeat(true);
      },
      recordSharedActivity(force) {
        const now = Date.now();
        if (!force && now - this.lastSharedActivityWriteAt < 1000) return;
        this.lastSharedActivityWriteAt = now;
        try { window.localStorage.setItem(SESSION_ACTIVITY_STORAGE_KEY, String(now)); } catch (_) {}
      },
      sharedActivityAt() {
        try {
          const value = Number(window.localStorage.getItem(SESSION_ACTIVITY_STORAGE_KEY));
          return Number.isFinite(value) && value > 0 ? value : 0;
        } catch (_) {
          return 0;
        }
      },
      resetActivityTimer() {
        if (this.activityTimerId) window.clearTimeout(this.activityTimerId);
        const sharedAt = this.sharedActivityAt();
        const remaining = sharedAt > 0
          ? Math.max(1, Math.min(SESSION_IDLE_LIMIT_MS, SESSION_IDLE_LIMIT_MS - (Date.now() - sharedAt)))
          : SESSION_IDLE_LIMIT_MS;
        this.activityTimerId = window.setTimeout(() => {
          this.expireInactiveSessions();
        }, remaining);
      },
      sendActivityHeartbeat(force) {
        const now = Date.now();
        if (!force && now - this.lastActivityHeartbeatAt < ACTIVITY_HEARTBEAT_INTERVAL_MS) return;
        this.lastActivityHeartbeatAt = now;
        const endpoints = [];
        if (this.auth.member) endpoints.push('/member/activity');
        if (this.auth.employee) endpoints.push('/employee/activity');
        endpoints.forEach((endpoint) => {
          fetch(endpoint, {
            method: 'POST',
            credentials: 'same-origin',
            keepalive: true
          }).catch(() => {});
        });
      },
      async expireInactiveSessions() {
        if (this.inactivityTriggered) return;
        const sharedAt = this.sharedActivityAt();
        if (sharedAt > 0 && Date.now() - sharedAt < SESSION_IDLE_LIMIT_MS) {
          this.resetActivityTimer();
          return;
        }
        this.inactivityTriggered = true;
        let xsrf = null;
        try {
          xsrf = await this.ensureCsrfCookie();
        } catch (_) {}
        const headers = xsrf ? { 'X-XSRF-TOKEN': xsrf } : {};
        const requests = [];
        if (this.auth.member) {
          requests.push(fetch('/member/logout', {
            method: 'POST', credentials: 'same-origin', headers, keepalive: true
          }));
        }
        if (this.auth.employee) {
          requests.push(fetch('/employee/logout', {
            method: 'POST', credentials: 'same-origin', headers, keepalive: true
          }));
        }
        try { await Promise.allSettled(requests); } catch (_) {}
        window.location.href = '/';
      }
    },
    async mounted() {
      await refreshMemberAuth();
      this.onDocumentClick = this.handleOutsideClick.bind(this);
      this.onEscapeKey = this.handleEscape.bind(this);
      document.addEventListener('click', this.onDocumentClick);
      document.addEventListener('keydown', this.onEscapeKey);
      this.startActivityTracking();
    },
    unmounted() {
      if (this.onDocumentClick) {
        document.removeEventListener('click', this.onDocumentClick);
      }
      if (this.onEscapeKey) {
        document.removeEventListener('keydown', this.onEscapeKey);
      }
      if (this.activityHandler) {
        ['pointerdown', 'keydown', 'scroll', 'touchstart'].forEach((eventName) => {
          document.removeEventListener(eventName, this.activityHandler);
        });
      }
      if (this.storageActivityHandler) {
        window.removeEventListener('storage', this.storageActivityHandler);
      }
      if (this.activityTimerId) {
        window.clearTimeout(this.activityTimerId);
        this.activityTimerId = null;
      }
      document.body.classList.remove('auth-modal-open');
    }
  };

  const Hero = {
    props: {
      slides: {
        type: Array,
        default: () => []
      },
      autoPlayMs: {
        type: Number,
        default: 4500
      }
    },
    data() {
      return {
        activeIndex: 0,
        autoPlayTimer: null,
        hovering: false,
        focusWithin: false,
        autoPlayPaused: false,
        reduceMotion: false
      };
    },
    computed: {
      normalizedSlides() {
        const raw = Array.isArray(this.slides) ? this.slides : [];
        const valid = raw.filter((item) => item && typeof item === 'object');
        if (valid.length > 0) {
          return valid.map((slide, index) => ({
            key: slide.key || `slide-${index}`,
            movieId: slide.movieId != null ? slide.movieId : null,
            title: slide.title || '現正熱映',
            subtitle: slide.subtitle || '',
            imageUrl: slide.imageUrl || '/images/sleep.jpg'
          }));
        }
        return [
          {
            key: 'fallback-slide',
            movieId: null,
            title: '很好睡電影院',
            subtitle: '',
            imageUrl: '/images/sleep.jpg'
          }
        ];
      },
      canNavigate() {
        return this.normalizedSlides.length > 1;
      },
      trackStyle() {
        return { transform: `translateX(-${this.activeIndex * 100}%)` };
      },
      autoPlayBlocked() {
        return this.hovering || this.focusWithin || this.autoPlayPaused || this.reduceMotion;
      },
      autoPlayButtonLabel() {
        if (this.reduceMotion) {
          return '已依系統動態效果設定停止自動輪播';
        }
        return this.autoPlayPaused ? '播放自動輪播' : '暫停自動輪播';
      }
    },
    watch: {
      normalizedSlides(nextSlides) {
        if (!Array.isArray(nextSlides) || nextSlides.length === 0) {
          this.activeIndex = 0;
          this.stopAutoPlay();
          return;
        }
        if (this.activeIndex >= nextSlides.length) {
          this.activeIndex = 0;
        }
        this.syncAutoPlay();
      }
    },
    methods: {
      goToSlide(index) {
        if (!this.canNavigate) return;
        const max = this.normalizedSlides.length;
        if (index < 0 || index >= max) return;
        this.activeIndex = index;
      },
      nextSlide() {
        if (!this.canNavigate) return;
        this.activeIndex = (this.activeIndex + 1) % this.normalizedSlides.length;
      },
      prevSlide() {
        if (!this.canNavigate) return;
        this.activeIndex = (this.activeIndex - 1 + this.normalizedSlides.length) % this.normalizedSlides.length;
      },
      stopAutoPlay() {
        if (this.autoPlayTimer) {
          clearInterval(this.autoPlayTimer);
          this.autoPlayTimer = null;
        }
      },
      startAutoPlay() {
        this.stopAutoPlay();
        if (!this.canNavigate || this.autoPlayBlocked) return;
        this.autoPlayTimer = setInterval(() => {
          this.nextSlide();
        }, Math.max(2500, this.autoPlayMs));
      },
      syncAutoPlay() {
        if (this.autoPlayBlocked) {
          this.stopAutoPlay();
          return;
        }
        this.startAutoPlay();
      },
      toggleAutoPlay() {
        if (this.reduceMotion) return;
        this.autoPlayPaused = !this.autoPlayPaused;
        this.syncAutoPlay();
      },
      onMouseEnter() {
        this.hovering = true;
        this.syncAutoPlay();
      },
      onMouseLeave() {
        this.hovering = false;
        this.syncAutoPlay();
      },
      onFocusIn() {
        this.focusWithin = true;
        this.syncAutoPlay();
      },
      onFocusOut(event) {
        if (event && event.currentTarget && event.currentTarget.contains(event.relatedTarget)) {
          return;
        }
        this.focusWithin = false;
        this.syncAutoPlay();
      },
      onImageError(event) {
        if (event && event.target) {
          event.target.src = '/images/sleep.jpg';
        }
      }
    },
    mounted() {
      if (typeof window.matchMedia === 'function') {
        this._motionQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
        this.reduceMotion = this._motionQuery.matches;
        this._motionChangeHandler = (event) => {
          this.reduceMotion = event.matches;
          this.syncAutoPlay();
        };
        if (typeof this._motionQuery.addEventListener === 'function') {
          this._motionQuery.addEventListener('change', this._motionChangeHandler);
        } else if (typeof this._motionQuery.addListener === 'function') {
          this._motionQuery.addListener(this._motionChangeHandler);
        }
      }
      this.startAutoPlay();
    },
    beforeUnmount() {
      this.stopAutoPlay();
      if (this._motionQuery && this._motionChangeHandler) {
        if (typeof this._motionQuery.removeEventListener === 'function') {
          this._motionQuery.removeEventListener('change', this._motionChangeHandler);
        } else if (typeof this._motionQuery.removeListener === 'function') {
          this._motionQuery.removeListener(this._motionChangeHandler);
        }
      }
      this._motionQuery = null;
      this._motionChangeHandler = null;
    },
    template: `
      <header
        class="hero hero-carousel"
        aria-label="現正熱映電影"
        aria-roledescription="輪播"
        @mouseenter="onMouseEnter"
        @mouseleave="onMouseLeave"
        @focusin="onFocusIn"
        @focusout="onFocusOut"
      >
        <div class="hero-inner">
          <span class="hero-label">現正熱映中</span>
          <img class="hero-badge" src="/images/sleep.jpg" alt="Very Sleepy Cinema 徽章" loading="eager" decoding="async" fetchpriority="high">
          <div class="hero-text">
            <h1>很好睡電影院</h1>
            <p class="hero-tagline">每個顧客都可以睡得很安穩</p>
          </div>
        </div>

        <div class="hero-carousel-wrap">
          <div class="hero-carousel-viewport">
            <div class="hero-carousel-track" :style="trackStyle">
              <article
                class="hero-slide"
                v-for="(slide, index) in normalizedSlides"
                :key="slide.key"
                :aria-hidden="index === activeIndex ? 'false' : 'true'"
              >
                <img
                  class="hero-slide-image"
                  :src="slide.imageUrl"
                  :alt="slide.title"
                  :loading="index === activeIndex ? 'eager' : 'lazy'"
                  decoding="async"
                  :fetchpriority="index === activeIndex ? 'high' : 'low'"
                  @error="onImageError"
                >
                <div class="hero-slide-overlay"></div>
                <div class="hero-slide-content">
                  <h2 class="hero-slide-title">{{ slide.title }}</h2>
                  <p v-if="slide.subtitle" class="hero-slide-subtitle">{{ slide.subtitle }}</p>
                  <router-link
                    v-if="slide.movieId !== null"
                    class="hero-slide-cta"
                    :to="'/movies/' + slide.movieId"
                    :tabindex="index === activeIndex ? 0 : -1"
                  >
                    詳閱場次
                  </router-link>
                </div>
              </article>
            </div>

            <button
              v-if="canNavigate"
              type="button"
              class="hero-nav hero-nav-prev"
              aria-label="上一張"
              @click="prevSlide"
            >
              ‹
            </button>
            <button
              v-if="canNavigate"
              type="button"
              class="hero-nav hero-nav-next"
              aria-label="下一張"
              @click="nextSlide"
            >
              ›
            </button>
          </div>

          <div v-if="canNavigate" class="hero-carousel-controls">
            <div class="hero-dots" aria-label="輪播指示">
              <button
                v-for="(slide, index) in normalizedSlides"
                :key="'dot-' + slide.key"
                type="button"
                class="hero-dot"
                :class="{ active: index === activeIndex }"
                :aria-label="'第 ' + (index + 1) + ' 張：' + slide.title"
                :aria-current="index === activeIndex ? 'true' : null"
                @click="goToSlide(index)"
              ></button>
            </div>
            <button
              type="button"
              class="hero-autoplay-toggle"
              :disabled="reduceMotion"
              :aria-label="autoPlayButtonLabel"
              :title="autoPlayButtonLabel"
              :aria-pressed="autoPlayPaused ? 'true' : 'false'"
              @click="toggleAutoPlay"
            >
              <span aria-hidden="true">{{ autoPlayPaused || reduceMotion ? '▶' : 'Ⅱ' }}</span>
            </button>
          </div>
        </div>
      </header>
    `
  };

  window.CinemaSpaShared = Object.freeze({
    LoadingState,
    ErrorState,
    authStore,
    refreshMemberAuth,
    currentSpaPath,
    bookingWindowStore,
    refreshBookingWindow,
    BookingWindowBanner,
    GlobalAuthWidget,
    Hero
  });
})(window);
