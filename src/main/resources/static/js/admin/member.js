/*
 * SCR-A-023 회원 관리 (templates/admin/member/list.html) — 더미 데이터 — 고객(TBL_MEMBER)만 조회 (ERD Q11)
 *  활성 회원만 표시(탈퇴 회원은 이름·번호가 파기돼 목록에서 제외) · 로그인 방식은 상세에만 · 삭제 기능 없음
 *  검색(이름·초성 / 숫자 → 휴대폰 번호·가입일) · 페이지(8명) · 행 클릭 → 상세
 */
(function () {
  const root = document.getElementById('memberList');
  if (!root) return;
  const $ = (sel, el = document) => el.querySelector(sel);
  const $$ = (sel, el = document) => [...el.querySelectorAll(sel)];
  const layer = window.CodeMoveAdmin || { open: (el) => { el.hidden = false; }, close: (el) => { el.hidden = true; } };
  const PER_PAGE = 8;
  const LOGIN = { '01': '카카오', '02': '네이버', '03': '애플' };
  const BADGE = {
    phone: '<span class="grid h-[22px] w-[22px] place-items-center rounded-full bg-white text-[#346538] ring-1 ring-[#346538]"><svg class="icon" width="12" height="12"><use href="/images/admin/icons-v2.svg#i-phone"/></svg></span>',
    '01': '<span class="grid h-[22px] w-[22px] place-items-center rounded-full bg-[#fee500]"><img alt="" class="h-3 w-3" src="/images/user/2a814.svg"></span>',
    '02': '<span class="grid h-[22px] w-[22px] place-items-center rounded-full bg-[#03c75a]"><img alt="" class="h-[10px] w-[10px]" src="/images/user/4a055.svg"></span>',
    '03': '<span class="grid h-[22px] w-[22px] place-items-center overflow-hidden rounded-full bg-black"><img alt="" class="h-[22px] w-[22px]" src="/images/user/38175.png"></span>',
  };

  const box = $('#memberRows');
  const searchBar = $('#memberSearchBar');
  const input = $('#memberSearchInput');
  const toggle = $('#memberSearchToggle');
  const detail = $('#memberDetail');
  let query = input.value;
  let page = 1;

  const digits = (v) => v.replace(/\D/g, '');
  const full = (d) => (d && d !== '-' ? `20${d}` : '-');
  const socials = (r) => (r.dataset.socials === '-' ? [] : r.dataset.socials.split(';').map((s) => s.split(':')));
  const rows = () => $$('[data-row]', box);

  // 검색: 이름 · 초성 · 휴대폰 번호 · 가입일 (규칙은 search.js)
  function matches(r) {
    const q = query.trim();
    if (!q) return true;
    return AdminSearch.name(r.dataset.name, q) || AdminSearch.digits(r.dataset.phone, q) || AdminSearch.date(r.dataset.joined, q);
  }

  function render() {
    const matched = rows().filter(matches);
    const pages = Math.max(1, Math.ceil(matched.length / PER_PAGE));
    page = Math.min(page, pages);
    rows().forEach((r) => { r.hidden = true; });
    matched.slice((page - 1) * PER_PAGE, page * PER_PAGE).forEach((r) => { r.hidden = false; });
    $('#memberEmpty').hidden = matched.length > 0;

    const pager = $('#memberPager');
    pager.hidden = matched.length <= PER_PAGE;
    pager.innerHTML = '';
    for (let p = 1; p <= pages; p += 1) {
      const b = document.createElement('button');
      b.type = 'button';
      b.textContent = p;
      b.setAttribute('aria-label', `${p}페이지로 이동`);
      b.className = `grid h-9 w-9 place-items-center rounded-full text-[15px] ${p === page ? 'bg-[#eef4f0] font-bold text-[#346538]' : 'font-medium text-[#888] hover:bg-[#eef0ee]'}`;
      b.addEventListener('click', () => { page = p; render(); });
      pager.appendChild(b);
    }
  }

  function openDetail(row) {
    const d = row.dataset;
    const values = {
      initial: d.name[0], name: d.name, phone: d.phone,
      verified: d.verified === 'Y' ? '완료' : '미인증',
      joined: full(d.joined), terms: full(d.terms),
    };
    $$('[data-f]', detail).forEach((el) => { if (el.dataset.f in values) el.textContent = values[el.dataset.f]; });
    const vChip = $('[data-f="verifiedChip"]', detail);
    vChip.className = `chip ${d.verified === 'Y' ? 'chip-done' : 'chip-review'}`;
    vChip.textContent = d.verified === 'Y' ? '본인인증 완료' : '미인증';

    const list = $('[data-f="logins"]', detail);
    list.innerHTML = '';
    const items = socials(row).length ? socials(row) : [['phone', null]];
    items.forEach(([code, date]) => {
      const li = $('#loginItemTemplate').content.firstElementChild.cloneNode(true);
      $('[data-badge]', li).outerHTML = BADGE[code];
      $('[data-label]', li).textContent = code === 'phone' ? '휴대전화' : LOGIN[code];
      const dateEl = $('[data-date]', li);
      if (date) dateEl.textContent = `연결일 ${full(date)}`; else dateEl.remove();
      list.appendChild(li);
    });
    layer.open(detail);
  }

  box.addEventListener('click', (e) => {
    const row = e.target.closest('[data-row]');
    if (!row) return;
    openDetail(row);
  });
  box.addEventListener('keydown', (e) => {
    const row = e.target.closest('[data-row]');
    if (row && e.target === row && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); openDetail(row); }
  });

  const setSearch = (open) => {
    searchBar.hidden = !open;
    toggle.setAttribute('aria-expanded', String(open));
    if (open) input.focus();
    else if (query) { input.value = ''; query = ''; page = 1; render(); }
  };
  toggle.addEventListener('click', () => setSearch(searchBar.hidden));
  input.addEventListener('input', () => { query = input.value; page = 1; render(); });
  $('#memberSearchClear').addEventListener('click', () => {
    if (input.value) { input.value = ''; query = ''; page = 1; render(); input.focus(); } else setSearch(false);
  });

  // 상태 미리보기
  const s = root.dataset.state;
  render();
  if (s === 'search' || s === 'empty') setSearch(true);
  if (s === 'detail') openDetail(rows()[0]);
})();
