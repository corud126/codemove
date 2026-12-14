/*
 * 온보딩 · 로그인 · 회원가입 화면 동작 (G-A01~A13)
 *  [data-onboarding]   슬라이드 전환 (data-autoplay="true" 일 때 3.5초 자동 전환 · 옆으로 밀기 · 가로 스크롤 · ←→ 키)
 *  [data-phone-input]  휴대폰 번호 010-0000-0000 형식 자동 입력
 *  [data-phone-login]  인증하기(발송) → 인증번호 입력칸 노출, 타이머, 로그인
 *  [data-signup]       이름·번호·개인정보 동의 시 '다음' 활성화 → 인증번호 발송 (입력값은 sessionStorage 에 임시 보관)
 *  [data-verify]       6자리 인증번호 입력칸 이동·붙여넣기, 타이머, 재발송, 인증 완료(가입)
 *  [data-auth-error]   서버가 돌려준 안내 문구 표시
 *  .is-disabled 버튼/링크는 클릭 무시
 *  서버 요청은 post() 로 보내고 {redirect} 면 이동, {message} 면 안내 문구를 띄운다
 */
(function () {
  const STORE_KEY = 'codemove.signup';

  function load() {
    try { return JSON.parse(sessionStorage.getItem(STORE_KEY)) || {}; } catch (_) { return {}; }
  }
  function save(patch) {
    try { sessionStorage.setItem(STORE_KEY, JSON.stringify(Object.assign(load(), patch))); } catch (_) { /* 저장 불가 환경 무시 */ }
  }

  function formatPhone(value) {
    const n = value.replace(/\D/g, '').slice(0, 11);
    if (n.length <= 3) return n;
    if (n.length <= 7) return `${n.slice(0, 3)}-${n.slice(3)}`;
    return `${n.slice(0, 3)}-${n.slice(3, 7)}-${n.slice(7)}`;
  }
  const digits = (value) => value.replace(/\D/g, '');

  function setEnabled(el, enabled) {
    if (!el) return;
    el.classList.toggle('is-disabled', !enabled);
    el.setAttribute('aria-disabled', String(!enabled));
  }

  /* 폼 값으로 POST. 응답 JSON 에 ok(성공 여부)를 붙여 돌려준다 */
  async function post(url, data) {
    try {
      const res = await fetch(url, { method: 'POST', body: new URLSearchParams(data || {}) });
      return Object.assign({ ok: res.ok }, await res.json());
    } catch (_) {
      return { ok: false, message: '잠시 후 다시 시도해 주세요.' };
    }
  }

  function showError(scope, message) {
    const el = scope.querySelector('[data-auth-error]');
    if (!el) return;
    el.textContent = message || '';
    el.hidden = !message;
  }

  /* 성공: 이동 / 실패: 안내 문구. redirect 가 없으면 응답을 그대로 돌려준다 */
  function follow(scope, result) {
    if (result.redirect) { location.href = result.redirect; return null; }
    showError(scope, result.ok ? '' : result.message);
    return result.ok ? result : null;
  }

  /* 카운트다운 타이머. el.dataset.seconds 부터 시작 */
  function startTimer(el, seconds) {
    if (!el) return;
    clearInterval(el._timer);
    let left = seconds ?? Number(el.dataset.seconds || 180);
    const render = () => {
      el.classList.toggle('expired', left === 0);
      el.textContent = left === 0 ? '시간 만료'
        : `${String(Math.floor(left / 60)).padStart(2, '0')}:${String(left % 60).padStart(2, '0')}`;
    };
    render();
    const end = Date.now() + left * 1000;   // 앱을 전환한 동안 타이머가 멈춰도 실제 시간 기준
    el._timer = setInterval(() => {
      left = Math.max(0, Math.ceil((end - Date.now()) / 1000));
      render();
      if (left === 0) clearInterval(el._timer);
    }, 1000);
  }

  document.addEventListener('click', (e) => {
    const disabled = e.target.closest('.is-disabled');
    if (disabled) { e.preventDefault(); e.stopPropagation(); }
  }, true);

  document.querySelectorAll('[data-phone-input]').forEach((input) => {
    input.addEventListener('input', () => { input.value = formatPhone(input.value); });
  });

  /* 온보딩: 3.5초마다 자동으로 넘어가고, 옆으로 밀거나(터치·마우스 끌기) 가로 스크롤(트랙패드·휠)로도 넘긴다.
     손으로 넘기면 자동 전환은 그 시점부터 다시 3.5초를 센다. 끝에서 넘기면 처음/마지막으로 돌아간다 */
  const onboarding = document.querySelector('[data-onboarding]');
  if (onboarding) {
    const slides = onboarding.querySelectorAll('[data-slide]');
    const dots = onboarding.querySelectorAll('[data-slide-to]');
    const total = slides.length;
    let current = Number([...slides].find((s) => !s.hidden)?.dataset.slide || 1);
    let timer;
    const visible = () => onboarding.querySelector('[data-slide]:not([hidden])');
    const show = (n, dir = 'next') => {
      current = ((n - 1 + total) % total) + 1;
      slides.forEach((s) => {
        const on = Number(s.dataset.slide) === current;
        s.hidden = !on;
        s.style.transform = s.style.opacity = s.style.transition = '';
        s.classList.toggle('from-left', on && dir === 'prev');
      });
      dots.forEach((d) => d.classList.toggle('pager-active', Number(d.dataset.slideTo) === current));
    };
    const autoplay = () => {
      if (onboarding.dataset.autoplay !== 'true') return;
      clearInterval(timer);
      timer = setInterval(() => show(current + 1), 3500);
    };
    const go = (dir) => { show(current + (dir === 'prev' ? -1 : 1), dir); autoplay(); };
    dots.forEach((d) => d.addEventListener('click', () => {
      const n = Number(d.dataset.slideTo);
      if (n !== current) show(n, n < current ? 'prev' : 'next');
      autoplay();
    }));

    // 밀어서 넘기기 (손가락·마우스). 버튼·링크에서 시작한 동작은 그대로 둔다
    const SWIPE = 40;   // 이만큼(px) 이상 옆으로 밀면 넘김
    let drag = null;
    onboarding.addEventListener('pointerdown', (e) => {
      if (e.button > 0 || e.target.closest('a, button, input, [role="button"], .onboarding-actions')) return;
      drag = { id: e.pointerId, x: e.clientX, y: e.clientY, dx: 0, horizontal: null };
      clearInterval(timer);
    });
    onboarding.addEventListener('pointermove', (e) => {
      if (!drag || e.pointerId !== drag.id) return;
      const dx = e.clientX - drag.x, dy = e.clientY - drag.y;
      if (drag.horizontal === null && Math.hypot(dx, dy) > 8) drag.horizontal = Math.abs(dx) > Math.abs(dy);
      if (!drag.horizontal) return;
      drag.dx = dx;
      const slide = visible();
      if (slide) {
        slide.style.transition = 'none';
        slide.style.transform = `translateX(${dx * 0.6}px)`;
        slide.style.opacity = String(Math.max(0.35, 1 - Math.abs(dx) / 400));
      }
    });
    const end = (e) => {
      if (!drag || (e && e.pointerId !== drag.id)) return;
      const { dx, horizontal } = drag;
      drag = null;
      if (horizontal && Math.abs(dx) >= SWIPE) { go(dx < 0 ? 'next' : 'prev'); return; }
      const slide = visible();   // 조금만 밀었으면 제자리로
      if (slide) {
        slide.style.transition = 'transform .2s ease, opacity .2s ease';
        slide.style.transform = ''; slide.style.opacity = '';
      }
      autoplay();
    };
    onboarding.addEventListener('pointerup', end);
    onboarding.addEventListener('pointercancel', end);
    onboarding.addEventListener('pointerleave', end);

    // 가로 스크롤 (트랙패드 두 손가락 · Shift+휠). 한 번 넘기면 잠깐 쉬어서 한 칸씩만 넘어가게
    let wheelLock = 0, wheelSum = 0;
    onboarding.addEventListener('wheel', (e) => {
      const dx = Math.abs(e.deltaX) >= Math.abs(e.deltaY) ? e.deltaX : (e.shiftKey ? e.deltaY : 0);
      if (!dx) return;
      e.preventDefault();
      if (Date.now() < wheelLock) return;
      wheelSum += dx;
      if (Math.abs(wheelSum) < 30) return;
      go(wheelSum > 0 ? 'next' : 'prev');
      wheelSum = 0; wheelLock = Date.now() + 600;
    }, { passive: false });

    // 키보드: 왼쪽·오른쪽 화살표
    document.addEventListener('keydown', (e) => {
      if (e.target.closest && e.target.closest('input, textarea')) return;
      if (e.key === 'ArrowRight') go('next');
      if (e.key === 'ArrowLeft') go('prev');
    });

    autoplay();
  }

  /* 휴대전화 로그인 */
  const phoneLogin = document.querySelector('[data-phone-login]');
  if (phoneLogin) {
    const phone = phoneLogin.querySelector('[data-phone-input]');
    const code = phoneLogin.querySelector('[data-code-input]');
    const send = phoneLogin.querySelector('[data-send-code]');
    const group = phoneLogin.querySelector('[data-code-group]');
    const timerEl = phoneLogin.querySelector('[data-timer]');
    const submit = phoneLogin.querySelector('[data-login-submit]');
    let sent = phoneLogin.dataset.sent === 'true';

    const sync = () => {
      const phoneReady = digits(phone.value).length === 11;
      send.classList.toggle('active', phoneReady);
      setEnabled(send, phoneReady);
      setEnabled(submit, sent && digits(code.value).length === 6);
    };
    phone.addEventListener('input', sync);
    code.addEventListener('input', () => {
      code.value = digits(code.value).slice(0, 6);
      code.classList.remove('is-focused');
      sync();
    });
    send.addEventListener('click', async () => {
      if (send.classList.contains('is-disabled')) return;
      const result = follow(phoneLogin, await post('/login/phone/send', { phone: phone.value }));
      if (!result) return;
      sent = true;
      send.textContent = '재인증';
      group.hidden = false;
      code.value = '';
      phoneLogin.querySelector('[data-phone-echo]').textContent = phone.value;
      startTimer(timerEl, result.seconds);
      code.focus();
      sync();
    });
    submit.addEventListener('click', async (e) => {
      e.preventDefault();
      follow(phoneLogin, await post('/login/phone', { phone: phone.value, code: code.value }));
    });
    if (sent) startTimer(timerEl);
    sync();
  }

  /* 회원가입 본인인증 정보 */
  const signup = document.querySelector('[data-signup]');
  if (signup) {
    const name = signup.querySelector('[data-name-input]');
    const phone = signup.querySelector('[data-phone-input]');
    const check = signup.querySelector('[data-terms-check]');
    const submit = signup.querySelector('[data-signup-submit]');
    const agreed = signup.dataset.agreed === 'true';
    const stored = load();
    if (!name.value && stored.name) name.value = stored.name;
    if (!phone.value && stored.phone) phone.value = stored.phone;
    check.classList.toggle('terms-checked', agreed);

    const sync = () => {
      setEnabled(submit, name.value.trim().length > 0 && digits(phone.value).length === 11 && agreed);
      save({ name: name.value.trim(), phone: phone.value });
    };
    name.addEventListener('input', sync);
    phone.addEventListener('input', sync);
    submit.addEventListener('click', async (e) => {
      e.preventDefault();
      follow(signup, await post('/signup', { name: name.value.trim(), phone: phone.value, agreed: agreed }));
    });
    sync();
  }

  /* 인증번호 입력 */
  const verify = document.querySelector('[data-verify]');
  if (verify) {
    const boxes = [...verify.querySelectorAll('.otp-box')];
    const timerEl = verify.querySelector('[data-timer]');
    const submit = verify.querySelector('[data-verify-submit]');

    const sync = () => {
      boxes.forEach((b) => b.classList.toggle('otp-filled', b.value !== ''));
      const ready = boxes.every((b) => b.value !== '');
      submit.classList.toggle('primary', ready);
      submit.classList.toggle('next-button', !ready);
      setEnabled(submit, ready);
    };
    const fill = (text, from) => {
      const nums = digits(text).split('');
      let i = from;
      nums.forEach((d) => { if (i < boxes.length) boxes[i++].value = d; });
      boxes[Math.min(i, boxes.length - 1)].focus();
      sync();
    };

    boxes.forEach((box, i) => {
      box.addEventListener('focus', () => box.select());
      box.addEventListener('input', () => {
        const value = digits(box.value);
        box.value = '';
        if (value) fill(value, i); else sync();
      });
      box.addEventListener('keydown', (e) => {
        if (e.key === 'Backspace' && !box.value && i > 0) boxes[i - 1].focus();
      });
      box.addEventListener('paste', (e) => {
        e.preventDefault();
        fill(e.clipboardData.getData('text'), i);
      });
    });

    verify.querySelector('[data-otp-resend]').addEventListener('click', async () => {
      const result = follow(verify, await post('/signup/verify/resend'));
      if (!result) return;
      boxes.forEach((b) => { b.value = ''; });
      startTimer(timerEl, result.seconds);
      boxes[0].focus();
      sync();
    });
    submit.addEventListener('click', async (e) => {
      e.preventDefault();
      const result = await post('/signup/verify', { code: boxes.map((b) => b.value).join('') });
      if (result.ok && result.redirect) {
        try { sessionStorage.removeItem(STORE_KEY); } catch (_) { /* 저장 불가 환경 무시 */ }
      }
      follow(verify, result);
    });

    startTimer(timerEl);
    sync();
  }
})();
