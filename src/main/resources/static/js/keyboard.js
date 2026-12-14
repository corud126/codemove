/*
 * 휴대폰 키보드가 올라오면 화면 틀을 키보드 위까지로 줄인다 (사용자 앱 · 관리자 웹 공통)
 *  - 안드로이드: viewport 의 interactive-widget=resizes-content 로 화면 높이가 줄고, 틀은 CSS 로 위 · 아래 끝에 붙어 따라온다
 *  - 아이폰: 화면 높이는 그대로이고 보이는 영역(visualViewport)만 줄어서, 그만큼 틀의 위 · 아래를 직접 맞춘다
 *  - 키보드가 열린 동안 html.kb-open: 하단 탭과 홈 버튼 자리 여백을 없앤다
 *  - 채팅처럼 끝을 보고 있던 화면은 줄어든 만큼 스크롤해 마지막 내용이 계속 보이게 한다
 */
(function () {
  const vv = window.visualViewport;
  const root = document.documentElement;
  const frame = document.querySelector('.app-shell, #adminFrame');
  if (!vv || !frame) return;
  const KEYBOARD = 120;   // 이보다 많이 줄면 키보드로 본다 (주소창은 이보다 작다)
  let full = { w: innerWidth, h: root.clientHeight };

  const typing = () => {
    const el = document.activeElement;
    return !!el && (el.isContentEditable || (/^(INPUT|TEXTAREA)$/.test(el.tagName) && !/^(checkbox|radio|file|button|submit|range)$/.test(el.type)));
  };
  // 높이가 줄기 전에 끝을 보고 있었는지 스크롤할 때마다 기억해 둔다
  const atEnd = new Map();
  frame.addEventListener('scroll', (e) => {
    const el = e.target;
    if (el.scrollTop > 0) atEnd.set(el, el.scrollHeight - el.clientHeight - el.scrollTop < 60);
  }, true);

  function fit() {
    if (vv.scale > 1.01) return;   // 두 손가락으로 확대한 상태
    const h = root.clientHeight;
    if (full.w !== innerWidth || !typing()) full = { w: innerWidth, h: Math.max(h, full.w === innerWidth && root.classList.contains('kb-open') ? full.h : 0) };
    full.h = Math.max(full.h, h);
    const covered = h - vv.height;
    const open = innerWidth < 480 && typing() && (covered > KEYBOARD || full.h - h > KEYBOARD);
    const opening = open && !root.classList.contains('kb-open');
    const bottomed = opening ? [...atEnd.keys()].filter((el) => atEnd.get(el)) : [];
    // 대화가 짧아 스크롤이 없던 채팅방도 마지막 말이 입력창 위에 보이게 한다
    if (opening) frame.querySelectorAll('.chat-screen, [data-messages-area]').forEach((el) => { if (!atEnd.has(el)) bottomed.push(el); });
    root.classList.toggle('kb-open', open);
    // 관리자 목록 검색: 검색창을 위로 올려 키보드 위에 결과가 보이게 한다
    if (opening && document.activeElement.matches('#adminFrame input[type=search]')) setTimeout(() => document.activeElement.parentElement.scrollIntoView({ block: 'start' }), 150);
    if (open && covered > KEYBOARD) {
      const zoom = parseFloat(getComputedStyle(root).getPropertyValue('--frame-zoom')) || 1;
      frame.style.top = `${vv.offsetTop / zoom}px`;
      frame.style.bottom = `${Math.max(0, h - vv.offsetTop - vv.height) / zoom}px`;
    } else {
      frame.style.top = frame.style.bottom = '';
    }
    bottomed.forEach((el) => { el.scrollTop = el.scrollHeight; });
  }
  vv.addEventListener('resize', fit);
  vv.addEventListener('scroll', fit);
  addEventListener('resize', fit);
  document.addEventListener('focusout', () => setTimeout(fit, 100));
})();
