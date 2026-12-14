/* 휴대폰 알림(웹 푸시) — 이 기기에서 켜기 · 끄기. 고객 앱 · 관리자 웹 공통 (script 의 data-role: member | admin)
   - window.CodemovePush: ready()(켤 수 있는지) · isOn() · enable() · disable()
   - 로그아웃하면 이 기기의 알림을 끈다 (다음에 로그인한 사람에게 가지 않게) */
(function () {
  const role = document.currentScript.dataset.role;
  const KEY = `codemove.push.${role}`;
  const SYNCED = `${KEY}.synced`;
  const supported = 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window;
  // 아이폰 · 아이패드는 홈 화면에 추가한 앱에서만 푸시를 쓸 수 있다
  const ios = /iPhone|iPad|iPod/.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
  const needsInstall = ios && !supported;
  const store = (s) => ({
    get: (k) => { try { return s().getItem(k); } catch (_) { return null; } },
    set: (k, v) => { try { v == null ? s().removeItem(k) : s().setItem(k, v); } catch (_) { /* 저장 불가 */ } },
  });
  const local = store(() => localStorage);
  const session = store(() => sessionStorage);

  let serverKey;
  const loadKey = () => {
    serverKey = serverKey || fetch('/push/key').then((r) => (r.ok ? r.json() : { key: '' })).then((d) => d.key).catch(() => '');
    return serverKey;
  };
  const bytes = (b64) => Uint8Array.from(atob(b64.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0));
  const current = async () => {
    const reg = supported && await navigator.serviceWorker.getRegistration('/');
    return reg ? reg.pushManager.getSubscription() : null;
  };
  const post = (path, body) => fetch(path, { method: 'POST', keepalive: true, body: new URLSearchParams({ role, ...body }) });
  const register = async (sub) => {
    const { endpoint, keys } = sub.toJSON();
    const res = await post('/push/on', { endpoint, p256dh: keys.p256dh, auth: keys.auth });
    if (!res.ok) throw new Error((await res.json().catch(() => ({}))).message || '알림을 켜지 못했어요. 잠시 후 다시 시도해 주세요.');
    local.set(KEY, 'on');
    session.set(SYNCED, '1');
  };

  const api = {
    ready: async () => (supported || needsInstall) && !!(await loadKey()),
    isOn: async () => supported && local.get(KEY) === 'on' && Notification.permission === 'granted' && !!(await current()),
    async enable() {
      if (needsInstall) throw new Error('공유 버튼에서 홈 화면에 추가한 뒤 켤 수 있어요.');
      if (await Notification.requestPermission() !== 'granted') throw new Error('브라우저 설정에서 알림을 허용해 주세요.');
      const key = await loadKey();
      await navigator.serviceWorker.register('/sw.js');
      const reg = await navigator.serviceWorker.ready;
      const options = { userVisibleOnly: true, applicationServerKey: bytes(key) };
      let sub;
      try {
        sub = await reg.pushManager.subscribe(options);
      } catch (e) {
        // 서버 키가 바뀐 예전 구독이 남아 있으면 지우고 다시
        const old = await reg.pushManager.getSubscription();
        if (!old) throw new Error('이 브라우저에서는 알림을 켤 수 없어요.');
        await old.unsubscribe();
        sub = await reg.pushManager.subscribe(options);
      }
      await register(sub);
    },
    async disable() {
      const sub = await current();
      if (sub) {
        const res = await post('/push/off', { endpoint: sub.endpoint });
        if (!res.ok) throw new Error('알림을 끄지 못했어요. 잠시 후 다시 시도해 주세요.');
      }
      local.set(KEY, null);
      session.set(SYNCED, null);
    },
  };
  window.CodemovePush = api;

  // 켜 둔 기기는 브라우저를 열 때마다 한 번 다시 등록 (주소가 바뀌었거나 다른 계정으로 로그인한 경우)
  if (/^\/(onboarding|login|admin\/login)/.test(location.pathname)) session.set(SYNCED, null);
  else if (supported && local.get(KEY) === 'on' && !session.get(SYNCED)) {
    api.isOn().then(async (on) => { if (on) await register(await current()); }).catch(() => {});
  }

  document.addEventListener('click', (e) => {
    const link = e.target.closest('a[href$="/logout"]');
    if (!link || local.get(KEY) !== 'on') return;
    e.preventDefault();
    const go = () => { location.href = link.href; };
    Promise.race([api.disable().catch(() => {}), new Promise((r) => setTimeout(r, 1500))]).then(go);
  });
})();
