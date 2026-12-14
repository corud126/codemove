/*
 * 사용자 앱 공통 동작 (data 속성 기반)
 *  data-open="#id"     클릭 시 대상 요소 열기 (hidden 해제)
 *  data-close          클릭 시 가장 가까운 [data-layer] 닫기 (또는 data-close="#id")
 *  data-tab="name"     같은 [data-tabs] 안에서 탭 전환, 패널은 [data-panel="name"]
 *  data-back="true"    들어온 화면으로 돌아가기 → js/nav.js (href = 기록이 없을 때 갈 기본 상위 화면)
 *  data-mode           일반/쉬운 모드 전환 (localStorage 유지, URL ?mode=easy|standard 우선)
 *
 * 쉬운 모드: .app-shell 에 .easy-mode, 하단 탭에 .easy-bottom-nav 가 붙는다.
 *  data-easy-only      쉬운 모드에서만 표시
 *  data-standard-only  일반 모드에서만 표시
 *  data-easy-class="x" 쉬운 모드일 때만 클래스 x 추가
 *  화면 JS는 CodeMove.mode() 로 현재 모드를 읽고, 'codemove:mode' 이벤트로 전환을 감지한다.
 */
(function () {
  const MODE_KEY = 'codemove.mode';

  /* ── 바텀시트: 열릴 때 아래에서 올라오고, 손잡이나 시트를 아래로 끌어내리면 닫힌다.
     시트 안 내용이 스크롤되는 중이면(맨 위가 아니면) 끌기 대신 스크롤이 먼저다.
     속도·곡선·닫히는 거리는 tokens.css 의 --motion-sheet · --ease-sheet · --sheet-close-distance */
  const SHEET = '.login-sheet, .personal-modal, .rd-cancel-sheet, .ed-doc-sheet, .reservation-filter-menu, .q-sheet';
  const SCRIM = ':scope > .scrim, :scope > .personal-modal-scrim, :scope > .rd-cancel-scrim, :scope > .q-scrim, :scope > .reservation-filter-dismiss';
  const reduced = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
  const token = (name, fallback) => getComputedStyle(document.documentElement).getPropertyValue(name).trim() || fallback;
  const ms = (v) => (v.endsWith('ms') ? parseFloat(v) : parseFloat(v) * 1000) || 280;
  const sheetOf = (layer) => layer && layer.querySelector(SHEET);
  const scrimOf = (layer) => layer && layer.querySelector(SCRIM);

  function playEnter(layer) {
    const sheet = sheetOf(layer);
    if (!sheet || reduced()) return;
    layer.classList.remove('layer-enter'); sheet.classList.remove('sheet-enter');
    void sheet.offsetWidth;
    layer.classList.add('layer-enter');
    if (getComputedStyle(sheet).animationName === 'none') sheet.classList.add('sheet-enter');
    setTimeout(() => { layer.classList.remove('layer-enter'); sheet.classList.remove('sheet-enter'); }, ms(token('--motion-sheet', '280ms')) + 40);
  }

  function animateOut(layer, from = 0) {
    const sheet = sheetOf(layer), scrim = scrimOf(layer);
    if (!sheet || reduced()) { layer.hidden = true; return; }
    const d = ms(token('--motion-sheet', '280ms')), ease = token('--ease-sheet', 'ease');
    sheet.style.transition = `translate ${d}ms ${ease}`;
    sheet.style.translate = `0 ${from}px`;
    void sheet.offsetWidth;
    sheet.style.translate = '0 100%';
    if (scrim) { scrim.style.transition = `opacity ${d}ms ${ease}`; scrim.style.opacity = '0'; }
    setTimeout(() => {
      layer.hidden = true;
      sheet.style.transition = sheet.style.translate = '';
      if (scrim) scrim.style.transition = scrim.style.opacity = '';
    }, d);
  }

  function open(target) {
    const el = typeof target === 'string' ? document.querySelector(target) : target;
    if (el) { el.hidden = false; playEnter(el); }
  }

  function close(target) {
    const el = typeof target === 'string' ? document.querySelector(target) : target;
    if (!el || el.hidden) return;
    if (sheetOf(el)) animateOut(el); else el.hidden = true;
  }

  // 끌어내리기
  let drag = null, eatClick = false;
  const scrollParent = (node, sheet) => {
    for (let n = node; n && n !== sheet.parentElement; n = n.parentElement) {
      const oy = getComputedStyle(n).overflowY;
      if ((oy === 'auto' || oy === 'scroll') && n.scrollHeight > n.clientHeight + 1) return n;
    }
    return null;
  };
  function dragStart(x, y, target) {
    const sheet = target.closest && target.closest(SHEET);
    if (!sheet || target.closest('input, textarea, select, [contenteditable]')) return;
    const layer = sheet.closest('[data-layer]');
    if (!layer || layer.hidden) return;
    drag = { sheet, layer, scrim: scrimOf(layer), x, y, t: performance.now(), dy: 0, on: false, scroller: scrollParent(target, sheet) };
  }
  function dragMove(x, y, e) {
    if (!drag) return;
    const dx = x - drag.x, dy = y - drag.y;
    if (!drag.on) {
      if (Math.abs(dy) < 8 || Math.abs(dy) < Math.abs(dx)) return;
      if (dy < 0 || (drag.scroller && drag.scroller.scrollTop > 0)) { drag = null; return; }
      drag.on = true; drag.y = y; drag.t = performance.now();
      drag.sheet.classList.add('is-sheet-dragging');
    }
    if (e.cancelable) e.preventDefault();
    drag.dy = Math.max(0, (y - drag.y) / (parseFloat(token('--frame-zoom', '1')) || 1));   // 화면 배율만큼 나눠 손가락과 같이 움직인다
    drag.v = drag.dy / Math.max(1, performance.now() - drag.t);
    drag.sheet.style.translate = `0 ${drag.dy}px`;
    if (drag.scrim) drag.scrim.style.opacity = String(Math.max(0, 1 - drag.dy / drag.sheet.offsetHeight));
  }
  function dragEnd() {
    if (!drag) return;
    const { sheet, layer, scrim, dy, on } = drag;
    drag = null;
    if (!on) return;
    eatClick = true; setTimeout(() => { eatClick = false; }, 0);
    sheet.classList.remove('is-sheet-dragging');
    const limit = sheet.offsetHeight * (parseFloat(token('--sheet-close-distance', '28%')) / 100);
    if (dy > limit || (dy > 24 && drag_v(sheet) > 0.6)) { animateOut(layer, dy); return; }
    const d = ms(token('--motion-sheet', '280ms')), ease = token('--ease-sheet', 'ease');
    sheet.style.transition = `translate ${d}ms ${ease}`; sheet.style.translate = '0 0';
    if (scrim) { scrim.style.transition = `opacity ${d}ms ${ease}`; scrim.style.opacity = ''; }
    setTimeout(() => { sheet.style.transition = sheet.style.translate = ''; if (scrim) scrim.style.transition = ''; }, d);
  }
  let lastV = 0; const drag_v = () => lastV;
  // 두 손가락(확대)이면 끌던 시트를 제자리로 돌려놓는다
  function dragCancel() {
    if (!drag) return;
    drag.sheet.classList.remove('is-sheet-dragging');
    drag.sheet.style.translate = '';
    if (drag.scrim) drag.scrim.style.opacity = '';
    drag = null;
  }
  document.addEventListener('touchstart', (e) => { const t = e.touches[0]; if (e.touches.length === 1) dragStart(t.clientX, t.clientY, e.target); else dragCancel(); }, { passive: true });
  document.addEventListener('touchmove', (e) => { const t = e.touches[0]; dragMove(t.clientX, t.clientY, e); if (drag) lastV = drag.v || 0; }, { passive: false });
  document.addEventListener('touchend', dragEnd); document.addEventListener('touchcancel', dragEnd);
  document.addEventListener('mousedown', (e) => { if (e.button === 0) dragStart(e.clientX, e.clientY, e.target); });
  document.addEventListener('mousemove', (e) => { dragMove(e.clientX, e.clientY, e); if (drag) lastV = drag.v || 0; });
  document.addEventListener('mouseup', dragEnd);
  document.addEventListener('click', (e) => { if (eatClick) { e.preventDefault(); e.stopPropagation(); eatClick = false; } }, true);
  // 다른 화면 스크립트가 hidden 을 직접 풀어도 올라오는 움직임을 준다
  new MutationObserver((list) => list.forEach((m) => { const l = m.target; if (l.matches('[data-layer]') && !l.hidden && !l.classList.contains('layer-enter')) playEnter(l); }))
    .observe(document.documentElement, { subtree: true, attributes: true, attributeFilter: ['hidden'] });

  let currentMode = 'standard';

  function applyMode(mode) {
    currentMode = mode === 'easy' ? 'easy' : 'standard';
    const easy = currentMode === 'easy';
    document.documentElement.dataset.mode = currentMode;
    document.querySelectorAll('.app-shell').forEach((shell) => shell.classList.toggle('easy-mode', easy));
    document.querySelectorAll('.bottom-nav').forEach((nav) => nav.classList.toggle('easy-bottom-nav', easy));
    document.querySelectorAll('[data-easy-class]').forEach((el) => {
      el.dataset.easyClass.split(' ').forEach((cls) => el.classList.toggle(cls, easy));
    });
    document.querySelectorAll('.mode-toggle [data-mode]').forEach((btn) => {
      btn.classList.toggle('mode-active', btn.dataset.mode === currentMode);
    });
    document.dispatchEvent(new CustomEvent('codemove:mode', { detail: currentMode }));
  }

  document.addEventListener('click', (e) => {
    const opener = e.target.closest('[data-open]');
    if (opener) {
      e.preventDefault();
      open(opener.dataset.open);
      return;
    }

    const closer = e.target.closest('[data-close]');
    if (closer) {
      e.preventDefault();
      close(closer.dataset.close || closer.closest('[data-layer]'));
      return;
    }

    const tab = e.target.closest('[data-tab]');
    if (tab) {
      const group = tab.closest('[data-tabs]');
      if (!group) return;
      group.querySelectorAll('[data-tab]').forEach((t) => t.classList.toggle('active', t === tab));
      group.querySelectorAll('[data-panel]').forEach((p) => {
        p.hidden = p.dataset.panel !== tab.dataset.tab;
      });
      return;
    }

    // 이전 버튼 [data-back="true"] 은 js/nav.js 가 처리 (들어온 경로로 돌아가기)

    const mode = e.target.closest('.mode-toggle [data-mode]');
    if (mode) {
      try { localStorage.setItem(MODE_KEY, mode.dataset.mode); } catch (_) { /* 저장 불가 환경 무시 */ }
      applyMode(mode.dataset.mode);
    }
  });

  document.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && e.target.matches('[role="button"]')) e.target.click();
    if (e.key === 'Escape') document.querySelectorAll('[data-layer]:not([hidden])').forEach(close);
  });

  let saved = 'standard';
  try { saved = localStorage.getItem(MODE_KEY) || 'standard'; } catch (_) { /* 기본값 사용 */ }
  const urlMode = new URLSearchParams(location.search).get('mode');
  if (urlMode === 'easy' || urlMode === 'standard') {
    saved = urlMode;
    try { localStorage.setItem(MODE_KEY, saved); } catch (_) { /* 저장 불가 환경 무시 */ }
  }
  applyMode(saved);

  // 실제 스크롤되는 요소: 프레임 안의 보이는 .screen (프레임 배율은 user-layout.html head 스크립트가 맞춘다)
  function scroller() {
    const screen = [...document.querySelectorAll('.app-shell > .screen')].find((el) => el.offsetParent !== null);
    return screen || document.scrollingElement;
  }

  // 확인용: ?scroll=end 로 열면 맨 아래로 스크롤
  if (new URLSearchParams(location.search).get('scroll') === 'end') {
    addEventListener('load', () => { const el = scroller(); el.scrollTop = el.scrollHeight; });
  }

  window.CodeMove = { open, close, mode: () => currentMode, scroller };
})();
