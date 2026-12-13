/*
 * 이전 버튼 — 들어온 경로로 돌아가기 (사용자 앱 · 관리자 웹 공통)
 *
 * 화면을 열 때마다 이 탭의 이동 경로(sessionStorage 'codemove.trail')에 지금 화면을 남긴다.
 *  1) ROOT  하단 탭(홈 · 내 이사 · 더보기) · 시작 화면 / 관리자 메뉴 화면
 *           → 경로를 비우고 여기서 새로 시작한다 (이 화면들에는 이전 버튼이 없다)
 *  2) 이미 경로에 있는 화면을 다시 열면(뒤로 가기 · 탭 전환 · 단계 이동 · 완료 후 목록 복귀)
 *           → 그 지점까지 잘라낸다. 왕복해도 경로가 쌓이지 않는다
 *  3) ONCE  작성 화면(견적 요청 · 후기 작성 · 본인 인증 · 견적서 등록 · 비밀번호 변경)
 *           → 다음 화면으로 넘어가면 경로에서 빠진다. 제출 후 [이전]을 눌러도 끝낸 작성 화면으로 가지 않는다
 * 화면 구분은 주소의 경로(pathname). 같은 화면의 탭 · 단계(?tab= · ?state=)는 한 칸으로 보고 마지막 주소를 기억한다.
 *
 * [data-back="true"] 를 누르면 경로의 바로 앞 화면으로 간다.
 *  - 바로 앞 화면이 브라우저 기록의 바로 앞(referrer)과 같으면 history.back() → 스크롤 · 목록 필터 · 입력값이 그대로
 *  - 아니면 location.replace(앞 화면 주소)
 *  - 경로가 없으면(알림 · 문자 링크로 바로 들어옴, 새 탭) 버튼의 href(기본 상위 화면)로 간다
 * 다른 스크립트에서 쓸 때: CodeMoveNav.back(기본 상위 화면 주소)
 */
(function () {
  const KEY = 'codemove.trail';
  const MAX = 20;
  const ROOT = [
    /^\/$/, /^\/home$/, /^\/move$/, /^\/more$/, /^\/onboarding$/, /^\/login$/,
    /^\/admin$/, /^\/admin\/home$/, /^\/admin\/login$/, /^\/admin\/estimates$/, /^\/admin\/schedule(\/manage)?$/,
    /^\/admin\/chats$/, /^\/admin\/reservations$/, /^\/admin\/reviews$/, /^\/admin\/members$/,
    /^\/admin\/notifications$/, /^\/admin\/video-analysis$/,
  ];
  const ONCE = [/^\/quote$/, /^\/more\/reviews\/new$/, /^\/signup\/verify$/, /^\/admin\/estimates\/new$/, /^\/admin\/password$/];

  const keyOf = (path) => (path.length > 1 ? path.replace(/\/+$/, '') : path) || '/';
  const is = (list, key) => list.some((rx) => rx.test(key));

  function read() {
    try { return JSON.parse(sessionStorage.getItem(KEY) || '[]'); } catch (_) { return []; }
  }
  function write(trail) {
    try { sessionStorage.setItem(KEY, JSON.stringify(trail.slice(-MAX))); } catch (_) { /* 저장 불가 환경: 버튼 href 로 이동 */ }
  }

  function record() {
    const here = { k: keyOf(location.pathname), u: location.pathname + location.search };
    let trail = read();
    if (is(ROOT, here.k)) {
      trail = [];
    } else {
      const i = trail.findIndex((s) => s.k === here.k);
      if (i >= 0) trail = trail.slice(0, i);
      else if (trail.length && is(ONCE, trail[trail.length - 1].k)) trail.pop();
    }
    trail.push(here);
    write(trail);
  }

  function back(fallback) {
    const trail = read();
    const here = keyOf(location.pathname);
    if (trail.length && trail[trail.length - 1].k === here) trail.pop();
    const prev = trail[trail.length - 1];
    if (!prev) {
      location.href = fallback && fallback !== '#' ? fallback : '/';
      return;
    }
    let ref = null;
    try {
      const r = new URL(document.referrer);
      if (r.origin === location.origin) ref = keyOf(r.pathname);
    } catch (_) { /* referrer 없음 */ }
    if (ref === prev.k && history.length > 1) history.back();
    else location.replace(prev.u);
  }

  // pageshow: 처음 열 때와 브라우저 뒤로 가기로 캐시에서 돌아올 때 모두 실행
  addEventListener('pageshow', record);

  document.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-back="true"]');
    if (!btn || e.defaultPrevented) return;
    e.preventDefault();
    back(btn.getAttribute('href'));
  });

  window.CodeMoveNav = { back };
})();
