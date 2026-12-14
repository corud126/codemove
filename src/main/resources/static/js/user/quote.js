/*
 * 이사 견적 6단계 (SCR-U-003~009)
 *  ?step=1~6&state=... 로 캡처 상태를 바로 연다 (templates/user/quote/index.html 상단 주석 참고).
 *  ?voice=on  쉬운 모드 음성 안내 켜짐 상태 (E-C21)
 *  서버 연동: 영상 업로드 · AI 분석 · 주소 검색 · 휴무/마감 · 예상 금액 · 요청 제출 (QuoteController)
 *  ?step= 캡처 미리보기는 서버 없이 더미 데이터로 동작한다 (PREVIEW).
 */
(function () {
  const root = document.getElementById('quote');
  if (!root) return;

  const $ = (sel, el = document) => el.querySelector(sel);
  const $$ = (sel, el = document) => Array.from(el.querySelectorAll(sel));
  const params = new URLSearchParams(location.search);
  const PREVIEW = params.has('step') || !root.dataset.today;
  const IMG = root.dataset.img || '/images/user/';
  const TOTAL = 6;
  const SIZE_FACTOR = { 소형: 0.75, 중형: 1, 대형: 1.25 };
  const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토'];
  const TODAY = PREVIEW ? new Date(2026, 1, 16) // 캡처 기준일: 2026년 2월 16일 이후 선택 가능
    : (([y, m, d]) => new Date(y, m - 1, d))(root.dataset.today.split('-').map(Number));
  // 고를 수 있는 가장 이른 이사일 (견적은 이사 N일 전까지 확정 → 서버가 오늘 + N일을 준다)
  const EARLIEST = PREVIEW || !root.dataset.earliest ? null
    : (([y, m, d]) => new Date(y, m - 1, d))(root.dataset.earliest.split('-').map(Number));
  const won = (n) => Number(n).toLocaleString('ko-KR');

  /* 서버 요청: 응답 JSON 에 ok(성공 여부)를 붙여 돌려준다 */
  async function request(url, options) {
    try {
      const res = await fetch(url, options);
      const body = await res.json().catch(() => ({}));
      return Object.assign({ ok: res.ok }, body);
    } catch (_) {
      return { ok: false, offline: true, message: '잠시 후 다시 시도해 주세요.' };
    }
  }
  const postJson = (url, data) => request(url, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data) });
  const NEXT_LABELS = {
    standard: ['다음', '다음', '다음', '다음', '다음', '견적 요청'],
    easy: ['영상 분석하기', '인식 품목 확인', '주소 입력하기', '날짜 선택하기', '견적 확인하기', '견적 요청하기'],
  };
  const VOICE_GUIDES = [
    '영상 올리기 단계입니다. 집 안 전체가 보이도록 촬영한 동영상을 올려주세요. 동영상 선택 버튼을 누르면 됩니다.',
    '짐 확인 단계입니다. 올려주신 영상에서 가구와 짐을 찾고 있습니다. 잠시 기다려주세요.',
    '이사 정보 단계입니다. 현재 사는 집의 종류와 원하는 포장 방식을 차례로 선택해주세요.',
    '주소 입력 단계입니다. 출발할 곳과 도착할 곳의 주소를 차례로 입력해주세요.',
    '날짜 선택 단계입니다. 달력에서 이사할 날짜를 고르고, 시간을 선택해주세요. 날짜를 아직 모르면 아직 날짜를 모르겠어요를 누르세요.',
    '견적 확인 단계입니다. 예상 금액과 입력한 이사 정보를 확인한 뒤 견적 요청하기를 눌러주세요.',
  ];
  const VOICE_GUIDE_DONE = '영상 분석이 끝났습니다. 찾은 짐 목록을 확인해주세요. 정보가 다르면 품목을 눌러 수정하고, 빠진 짐은 빠진 품목 추가하기를 누르세요.';

  /* 품목 카탈로그: 이름 → [아이콘, 예전 중형 CBM, 카테고리, {소형 · 중형 · 대형: 1개 CBM(품목기준표)}] — 서버 표(ItemCatalog)를 받고, 미리보기에서는 아래 기본값 */
  const CATALOG = window.QUOTE_CATALOG || {
    냉장고: ['item-fridge', 1.8], 김치냉장고: ['item-fridge', 0.9], 침대: ['item-bed', 2.4], 소파: ['item-sofa', 2.1],
    이사박스: ['item-box', 4.6 / 13], 세탁기: ['item-washer', 1.2], 건조기: ['item-washer', 1.0],
    테이블: ['item-table', 0.7 / 0.75], '식탁·테이블': ['item-table', 0.7 / 0.75], 책상: ['item-table', 0.9],
    TV: ['item-tv', 0.4], TV장: ['item-table', 0.6], 옷장: ['item-wardrobe', 2.0], 서랍장: ['item-wardrobe', 0.9],
    책장: ['item-wardrobe', 1.0], 수납장: ['item-wardrobe', 0.8], 화장대: ['item-table', 0.6],
  };
  const catalog = (name) => CATALOG[name] || ['item-box', 0.5];

  /* 캡처 미리보기용 주소 (실제 검색은 GET /quote/address) */
  const MOCK_ADDRESSES = [
    { road: '서울 강남구 테헤란로 123', jibun: '지번 역삼동 123-45' },
    { road: '서울 강남구 테헤란로 152', jibun: '지번 역삼동 678-9' },
    { road: '서울 강남구 강남대로 396', jibun: '지번 역삼동 831-2' },
    { road: '서울 서초구 서초대로 456', jibun: '지번 서초동 1321-5' },
    { road: '경기 성남시 분당구 판교역로 235', jibun: '지번 삼평동 681' },
    { road: '경기 수원시 영통구 광교중앙로 145', jibun: '지번 이의동 1336' },
  ];

  /* aiIndex: AI 인식 결과 순번 (사용자가 추가한 품목은 null) — 제출 때 신뢰도·출처를 찾는 데 쓴다 */
  const newItem = (name, size, count, review, aiIndex = null) => {
    const [icon, base, , sizes] = catalog(name);
    return { name, size, count, base, sizes, icon, review: !!review, aiIndex };
  };

  const state = {
    step: 1,
    video: '',
    analysis: 'analyzing',
    items: [ // 캡처 미리보기용 — 실제로는 AI 분석 결과로 바뀐다
      newItem('냉장고', '중형', 1, false, 0), newItem('침대', '중형', 1, false, 1), newItem('소파', '중형', 1, true, 2),
      newItem('이사박스', '중형', 13, false, 3), newItem('세탁기', '중형', 1, false, 4), newItem('테이블', '소형', 1, false, 5),
    ],
    house: '', pack: '',
    addr: { from: { sel: null, detail: '' }, to: { sel: null, detail: '' } },
    view: { y: TODAY.getFullYear(), m: TODAY.getMonth() },
    date: null,
    time: '오전', // 희망 시간대: 오전 · 오후 · 상관없음
    dateUnknown: false,
    voice: false,
  };
  let analysisTimer = 0;
  let submitting = false;

  const mode = () => (window.CodeMove && CodeMove.mode ? CodeMove.mode() : 'standard');
  const open = (sel) => { const el = $(sel); if (el) el.hidden = false; };
  const close = (sel) => { const el = $(sel); if (el) el.hidden = true; };
  const cbmOf = (it) => (it.sizes && it.sizes[it.size] != null ? it.sizes[it.size] : it.base * SIZE_FACTOR[it.size]) * it.count;
  const fmt = (n) => n.toFixed(1);
  const dateLabel = (d) => `${d.m + 1}월 ${d.d}일 (${WEEKDAYS[new Date(d.y, d.m, d.d).getDay()]})`;

  /* ── 단계 렌더링 ── */
  function canNext() {
    switch (state.step) {
      case 1: return !!state.video;
      case 2: return state.analysis === 'done';
      case 3: return !!(state.house && state.pack);
      case 4: return !!(state.addr.from.sel && state.addr.to.sel);
      case 5: return !!state.date;
      default: return true;
    }
  }

  function renderChrome() {
    $$('[data-q-step]', root).forEach((s) => { s.hidden = Number(s.dataset.qStep) !== state.step; });
    $('[data-q-progress]', root).style.width = `${(state.step / TOTAL) * 100}%`;
    $('[data-q-stepno]', root).textContent = `${state.step}/${TOTAL}`;
    const next = $('[data-q-next]', root);
    next.textContent = NEXT_LABELS[mode() === 'easy' ? 'easy' : 'standard'][state.step - 1];
    // 날짜 미정으로 예상 금액을 본 뒤에는 요청 전에 날짜를 고르게 한다
    if (state.step === TOTAL && (state.dateUnknown || !state.date)) next.textContent = '날짜 고르고 견적 요청';
    next.disabled = !canNext();
    next.classList.toggle('primary', canNext());
  }

  function renderUpload() {
    const card = $('[data-q-upload]', root);
    card.classList.toggle('uploaded', !!state.video);
    $('.q-upload-empty', card).hidden = !!state.video;
    $('.q-upload-done', card).hidden = !state.video;
    if (state.video) $('[data-q-video-name]', card).textContent = state.video;
  }

  function renderAnalysis() {
    $$('[data-q-analysis]', root).forEach((el) => { el.hidden = el.dataset.qAnalysis !== state.analysis; });
  }

  function renderItems() {
    const list = $('[data-q-items]', root);
    const tpl = $('#qItemRow');
    list.replaceChildren(...state.items.map((it, i) => {
      const li = tpl.content.firstElementChild.cloneNode(true);
      const row = $('.q-item', li);
      row.dataset.qItem = i;
      row.setAttribute('aria-label', `${it.name} 수정`);
      $('.q-item-icon img', li).src = `${IMG}${it.icon}.svg`;
      const name = $('.q-item-copy strong', li);
      name.textContent = it.name;
      if (it.review) {
        const em = document.createElement('em');
        em.textContent = '확인 필요';
        name.append(em);
      }
      $('.q-item-copy small', li).textContent = `${it.size} · ${it.count}개`;
      $('b', row).textContent = `${fmt(cbmOf(it))} CBM`;
      return li;
    }));
    $('[data-q-total-count]', root).textContent = totalCount();
    $('[data-q-total-cbm]', root).textContent = fmt(totalCbm());
  }
  const totalCount = () => state.items.reduce((s, it) => s + it.count, 0);
  const totalCbm = () => state.items.reduce((s, it) => s + cbmOf(it), 0);

  function renderOptions() {
    $$('[data-q-house]', root).forEach((b) => setOption(b, b.dataset.qHouse === state.house));
    $$('[data-q-pack]', root).forEach((b) => setOption(b, b.dataset.qPack === state.pack));
  }
  function setOption(btn, on) {
    btn.classList.toggle('active', on);
    btn.setAttribute('aria-checked', on);
  }

  /* 서버로 보내는 입력값 (QuoteForm) */
  function payload() {
    const addr = (a) => ({ road: a.sel ? a.sel.road : '', detail: a.detail });
    return {
      items: state.items.map((it) => ({ name: it.name, size: it.size, count: it.count, aiIndex: it.aiIndex ?? null, review: !!it.review })),
      house: state.house,
      pack: state.pack,
      from: addr(state.addr.from),
      to: addr(state.addr.to),
      date: state.dateUnknown || !state.date ? null : ymd(state.date.y, state.date.m, state.date.d),
      time: state.time,
    };
  }

  /* 예상 금액: 서버 계산 (요금표 최소~최대, 날짜가 있으면 할증 포함) */
  let estimateSeq = 0;
  async function loadEstimate() {
    const seq = ++estimateSeq;
    const result = await postJson('/quote/estimate', payload());
    if (seq !== estimateSeq || !result.ok) return;
    const range = result.min !== result.max;
    $('[data-q-price]', root).textContent = range ? `${won(result.min)} ~ ${won(result.max)}` : won(result.amount);
    $('.q-estimate-price', root).classList.toggle('is-range', range);
    $('[data-q-sum-items]', root).textContent = `${result.count}개 · ${fmt(Number(result.cbm))} CBM`;
  }

  function renderSummary() {
    const unknown = state.dateUnknown || !state.date;
    if (PREVIEW) {
      $('[data-q-price]', root).textContent = unknown ? '400,000 ~ 480,000' : '410,000';
      $('.q-estimate-price', root).classList.toggle('is-range', unknown);
    }
    else { $('[data-q-price]', root).textContent = '-'; loadEstimate(); }
    $('[data-q-sum-date]', root).hidden = unknown;
    $('[data-q-sum-date-pick]', root).hidden = !unknown;
    if (!unknown) {
      $('[data-q-sum-date]', root).textContent = `${dateLabel(state.date)} ${state.time === '상관없음' ? '· 시간 상관없음' : state.time}`;
    }
    const short = (sel) => (sel ? sel.road.split(' ').slice(1).join(' ') : '—');
    $('[data-q-sum-from]', root).textContent = short(state.addr.from.sel);
    $('[data-q-sum-to]', root).textContent = short(state.addr.to.sel);
    $('[data-q-sum-type]', root).textContent = state.house && state.pack ? `${state.house} · ${state.pack}` : '—';
    $('[data-q-sum-items]', root).textContent = `${totalCount()}개 · ${fmt(totalCbm())} CBM`;
    $('[data-q-note]', root).textContent = unknown ? '날짜에 따라 실제 금액은 달라질 수 있어요.' : '담당자 검토 후 금액이 확정돼요.';
  }

  function render() {
    renderChrome();
    if (state.step === 1) renderUpload();
    if (state.step === 2) { renderAnalysis(); renderItems(); }
    if (state.step === 3) renderOptions();
    if (state.step === 5) renderCalendar();
    if (state.step === 6) renderSummary();
  }

  function go(step) {
    clearTimeout(analysisTimer);
    state.step = Math.min(TOTAL, Math.max(1, step));
    if (state.step === 2 && state.analysis !== 'done') {
      state.analysis = 'analyzing';
      if (PREVIEW) analysisTimer = setTimeout(() => { state.analysis = 'done'; render(); speak(); }, 1800);
      else analyze();
    }
    render();
    CodeMove.scroller().scrollTo(0, 0);
    // 미리보기만 주소에 단계를 남긴다 (실제 요청은 새로고침하면 처음부터 — 영상·분석 결과가 서버 세션에 있음)
    if (PREVIEW) {
      try {
        const url = new URL(location.href);
        url.searchParams.set('step', state.step);
        url.searchParams.delete('state');
        history.replaceState(null, '', url);
      } catch (_) { /* URL 갱신 불가 환경 무시 */ }
    }
    speak();
    guardBack();
  }

  /*
   * 휴대폰의 뒤로 가기(버튼 · 밀기): 작성 화면을 벗어나지 않고 열린 시트를 닫거나 앞 단계로 간다.
   * 2단계부터 브라우저 기록을 한 칸 만들어 두고, 뒤로 가기가 그 칸을 쓰면 앞 단계로 옮긴 뒤 다시 만든다
   */
  function guardBack() {
    if (!PREVIEW && state.step > 1 && !(history.state && history.state.q)) history.pushState({ q: 1 }, '');
  }
  addEventListener('popstate', () => {
    if (PREVIEW || (history.state && history.state.q)) return;
    const layers = [...document.querySelectorAll('[data-layer]:not([hidden])')];
    if (layers.length) { CodeMove.close(layers[layers.length - 1]); guardBack(); return; }
    if (state.step > 1) go(state.step - 1); else history.back();
  });

  /*
   * AI 분석 (POST /quote/analyze → 분석 중이면 GET /quote/analyze/status 를 몇 초마다).
   * 실제 분석은 몇 분 걸려 화면을 떠나도 되고, 끝나면 알림 → /quote 로 돌아오면 이어서 본다.
   * 분석 화면이 너무 짧게 스치지 않도록 최소 1.2초 보여준다.
   */
  const POLL_MS = 4000;
  const ANALYZING_SUB = '촬영한 영상을 바탕으로 짐의 종류와 부피를 확인합니다.';
  const DONE_SUB = '품목을 눌러 크기와 수량을 고칠 수 있어요.';
  /*
   * 진행률: Gemini 는 진행 상황을 알려 주지 않아 예상 시간(ETA_SEC, 실측 30~40초) 기준으로 채운다.
   * 예상 시간까지 90%, 넘으면 99% 쪽으로 천천히, 끝나면 100%. 서버가 알려 준 경과 시간(elapsedSec)에 맞춘다
   */
  const ETA_SEC = 40;
  let etaStart = 0;
  let etaTimer = null;
  function etaShow(elapsedSec) {
    const box = $('[data-q-eta]', root);
    if (!box) return;
    if (elapsedSec != null) etaStart = Date.now() - elapsedSec * 1000;
    else if (!etaStart) etaStart = Date.now();
    box.hidden = false;
    $('[data-q-eta-ring]', root).removeAttribute('hidden');
    clearInterval(etaTimer);
    etaTick();
    etaTimer = setInterval(etaTick, 1000);
  }
  function etaTick() {
    if (state.step !== 2 || state.analysis === 'done') { etaStop(); return; }
    const t = (Date.now() - etaStart) / 1000;
    const pct = t < ETA_SEC ? 90 * t / ETA_SEC : 90 + 9 * (1 - Math.exp(-(t - ETA_SEC) / ETA_SEC));
    const left = Math.ceil(ETA_SEC - t);
    $('[data-q-eta-bar]', root).style.strokeDashoffset = 100 - pct;
    $('[data-q-eta-pct]', root).textContent = `${Math.floor(pct)}%`;
    $('[data-q-eta-text]', root).textContent = left > 0 ? `약 ${left}초 남았어요` : '거의 다 됐어요';
  }
  function etaStop(done) {
    clearInterval(etaTimer);
    etaStart = 0;
    if (done) {
      $('[data-q-eta-bar]', root).style.strokeDashoffset = 0;
      $('[data-q-eta-pct]', root).textContent = '100%';
    }
  }
  async function analyze(again) {
    etaStart = 0;
    etaShow();
    const [result] = await Promise.all([postJson(`/quote/analyze${again ? '?again=true' : ''}`, {}),
      new Promise((r) => { analysisTimer = setTimeout(r, 1200); })]);
    handleAnalysis(result);
  }
  async function pollAnalysis() {
    if (state.step !== 2 || state.analysis === 'done') return;
    const result = await request('/quote/analyze/status');
    // 잠깐 끊긴 것(통신 · 앱 전환)은 실패가 아니다: 서버는 계속 분석 중이라 다시 확인한다
    if (result.offline) { analysisTimer = setTimeout(pollAnalysis, POLL_MS); return; }
    handleAnalysis(result);
  }
  function handleAnalysis(result) {
    if (state.step !== 2) return;
    if (!result.ok || result.state === 'MISSING') {
      alert(result.message || '영상을 분석하지 못했어요. 다시 올려 주세요.');
      go(1);
      return;
    }
    if (result.state === 'RUNNING') {
      $('[data-q-analyzing-sub]', root).textContent = '몇 분 걸릴 수 있어요. 화면을 나가도 분석이 끝나면 알림으로 알려 드려요.';
      etaShow(result.elapsedSec);
      analysisTimer = setTimeout(pollAnalysis, POLL_MS);
      return;
    }
    etaStop(true);
    $('[data-q-analyzing-sub]', root).textContent = ANALYZING_SUB;
    const outcome = result.outcome;
    if (result.state === 'FAILED') {
      analysisFailed(outcome);
      return;
    }
    state.items = result.items.map((it) => newItem(it.name, it.size, it.count, it.review, it.aiIndex));
    // 일부만 보였거나 확인 필요가 많으면 안내 문구를 바꾸고, 확인 질문을 함께 보여 준다
    $('[data-q-done-sub]', root).textContent = outcome && outcome.type === 'PARTIAL' ? outcome.message : DONE_SUB;
    const questions = result.questions || [];
    const box = $('[data-q-questions]', root);
    $('ul', box).replaceChildren(...questions.map((q) => Object.assign(document.createElement('li'), { textContent: q })));
    box.hidden = !questions.length;
    state.analysis = 'done';
    render();
    speak();
  }
  /* 다시 찍기(영상 품질 · 짐 안 보임) → 1단계, 나중에 다시(분석이 몰림) → 다시 분석, 횟수를 다 쓰면 품목 직접 입력 */
  function analysisFailed(outcome) {
    const o = outcome || { title: '영상을 분석하지 못했어요', message: '다시 올려 주세요.', tips: [], actions: [] };
    const tips = (o.tips || []).length ? `\n\n${o.tips.map((t) => `· ${t}`).join('\n')}` : '';
    const keys = (o.actions || []).map((a) => a.key);
    if (keys.includes('reanalyze') && confirm(`${o.title}\n${o.message}\n\n지금 다시 분석할까요?`)) {
      analyze(true);
      return;
    }
    if (keys.includes('manual') && !keys.includes('reanalyze') && !keys.includes('retake')) {
      alert(`${o.title}\n${o.message}`);
      state.items = [];
      $('[data-q-done-sub]', root).textContent = '빠진 품목 추가하기로 짐을 넣어 주세요.';
      $('[data-q-questions]', root).hidden = true;
      state.analysis = 'done';
      render();
      return;
    }
    alert(`${o.title}\n${o.message}${tips}`);
    state.video = '';
    go(1);
  }

  /* ── 1. 영상 업로드 (POST /quote/video) ── */
  $('[data-q-video]', root).addEventListener('change', async (e) => {
    const file = e.target.files && e.target.files[0];
    if (!file) return;
    // 파일 한도(분 단위 제한 없음): 큰 파일을 끝까지 올린 뒤 거절하지 않도록 먼저 확인
    const maxMb = Number(root.dataset.maxVideoMb) || 500;
    if (file.size > maxMb * 1024 * 1024) {
      alert(`영상은 ${maxMb}MB까지 올릴 수 있어요. 화질을 FHD(1080p)로 바꾸거나 조금 더 짧게 찍어 주세요.`);
      e.target.value = '';
      return;
    }
    if (!PREVIEW) {
      const form = new FormData();
      form.append('video', file);
      $('[data-q-next]', root).disabled = true;
      const hint = $('.q-upload-empty small', root);
      const hintText = hint && hint.textContent;
      if (hint) hint.textContent = '영상을 올리는 중이에요';
      e.target.disabled = true;
      const result = await request('/quote/video', { method: 'POST', body: form });
      e.target.disabled = false;
      if (hint) hint.textContent = hintText;
      if (!result.ok) {
        alert(result.message || '영상을 올리지 못했어요. 다시 시도해 주세요.');
        e.target.value = '';
        renderChrome();
        return;
      }
    }
    state.video = file.name;
    // 첨부 카드: 첫 장면 썸네일 · 용량 · 길이
    const card = $('[data-q-upload]', root);
    const preview = $('[data-q-video-preview]', card);
    const mb = `${(file.size / 1024 / 1024).toFixed(1)}MB`;
    $('[data-q-video-meta]', card).textContent = mb;
    if (preview.src) URL.revokeObjectURL(preview.src);
    preview.src = URL.createObjectURL(file);
    preview.onloadedmetadata = () => {
      const s = Math.round(preview.duration || 0);
      if (s) $('[data-q-video-meta]', card).textContent = `${mb} · ${s >= 60 ? `${Math.floor(s / 60)}분 ` : ''}${s % 60}초`;
      try { preview.currentTime = Math.min(0.5, (preview.duration || 1) / 2); } catch (_) { /* 미리보기 불가 */ }
    };
    state.analysis = 'analyzing';
    render();
  });

  /* ── 2. 품목 수정·추가 시트 ── */
  let draft = null;
  let draftIndex = -1; // -1 = 새 품목 추가

  /* keepDraft: 종류 변경 시트에서 돌아올 때는 수정 중인 값(크기·수량·종류)을 유지 */
  function openEdit(index, keepDraft) {
    draftIndex = index;
    if (!keepDraft && index >= 0) draft = { ...state.items[index] };
    renderEdit();
    close('#qPickSheet');
    open('#qEditSheet');
  }

  function renderEdit() {
    const sheet = $('#qEditSheet');
    $('[data-q-edit-icon]', sheet).src = `${IMG}${draft.icon}.svg`;
    $('[data-q-edit-name]', sheet).textContent = draft.name;
    $$('[data-size]', sheet).forEach((b) => {
      const on = b.dataset.size === draft.size;
      b.classList.toggle('active', on);
      b.setAttribute('aria-checked', on);
    });
    $('[data-q-edit-count]', sheet).textContent = draft.count;
    $('[data-q-edit-cbm]', sheet).textContent = `${fmt(cbmOf(draft))} CBM`;
    $('[data-q-delete]', sheet).hidden = draftIndex < 0;
    $('[data-q-save]', sheet).textContent = draftIndex < 0 ? '품목 추가' : '수정 완료';
  }

  let pickMode = 'type';
  function openPicker(m) {
    pickMode = m;
    const sheet = $('#qPickSheet');
    $('[data-q-pick-title]', sheet).textContent = m === 'type' ? '종류 변경' : '품목 추가';
    $('[data-q-pick-back]', sheet).hidden = m !== 'type';
    const search = $('[data-q-pick-search]', sheet);
    search.value = '';
    search.placeholder = m === 'type' ? '품목 검색' : '품목 이름을 검색하세요';
    filterPicker('');
    const current = m === 'type' && draft ? draft.name : '';
    let panel = 'furniture';
    $$('[data-q-pick]', sheet).forEach((b) => {
      const on = b.dataset.qPick === current;
      b.classList.toggle('active', on);
      if (on) panel = b.closest('[data-panel]').dataset.panel;
    });
    $$('[data-tab]', sheet).forEach((t) => t.classList.toggle('active', t.dataset.tab === panel));
    $$('[data-panel]', sheet).forEach((p) => { p.hidden = p.dataset.panel !== panel; });
    $('.q-pick-scroll', sheet).scrollTop = 0;
    close('#qEditSheet');
    open('#qPickSheet');
  }

  function filterPicker(q) {
    const sheet = $('#qPickSheet');
    const query = q.trim();
    $('.q-pick-body', sheet).classList.toggle('q-searching', !!query);
    let any = false;
    $$('[data-q-pick]', sheet).forEach((b) => {
      const show = !query || b.dataset.qPick.includes(query);
      b.parentElement.hidden = !show;
      if (show && query) any = true;
    });
    $('[data-q-pick-empty]', sheet).hidden = !query || any;
  }

  $('[data-q-items]', root).addEventListener('click', (e) => {
    const row = e.target.closest('[data-q-item]');
    if (row) openEdit(Number(row.dataset.qItem));
  });
  $('[data-q-add]', root).addEventListener('click', () => { draft = null; openPicker('add'); });

  $('#qEditSheet').addEventListener('click', (e) => {
    const size = e.target.closest('[data-size]');
    if (size) { draft.size = size.dataset.size; renderEdit(); return; }
    if (e.target.closest('[data-q-minus]')) { draft.count = Math.max(1, draft.count - 1); renderEdit(); return; }
    if (e.target.closest('[data-q-plus]')) { draft.count += 1; renderEdit(); return; }
    if (e.target.closest('[data-q-open-type]')) { openPicker('type'); return; }
    if (e.target.closest('[data-q-delete]')) {
      state.items.splice(draftIndex, 1);
      close('#qEditSheet');
      render();
      return;
    }
    if (e.target.closest('[data-q-save]')) {
      const saved = { ...draft, review: false };
      if (draftIndex < 0) state.items.push(saved);
      else state.items[draftIndex] = saved;
      close('#qEditSheet');
      render();
    }
  });

  $('#qPickSheet').addEventListener('click', (e) => {
    if (e.target.closest('[data-q-pick-back]')) { openEdit(draftIndex, true); return; }
    const pick = e.target.closest('[data-q-pick]');
    if (!pick) return;
    const name = pick.dataset.qPick;
    const [icon, base, , sizes] = catalog(name);
    if (pickMode === 'type') {
      Object.assign(draft, { name, icon, base, sizes });
    } else {
      draft = newItem(name, '중형', 1);
      draftIndex = -1;
    }
    openEdit(draftIndex, true);
  });
  $('[data-q-pick-search]').addEventListener('input', (e) => filterPicker(e.target.value));

  /* ── 3. 이사 정보 ── */
  root.addEventListener('click', (e) => {
    const house = e.target.closest('[data-q-house]');
    const pack = e.target.closest('[data-q-pack]');
    if (!house && !pack) return;
    if (house) state.house = house.dataset.qHouse;
    if (pack) state.pack = pack.dataset.qPack;
    renderOptions();
    renderChrome();
  });
  /* 포장 방식 안내: 부제목 끝 ⓘ (일반 · 쉬운 모드에 하나씩, 같은 설명을 펼치고 접는다) */
  const packHelps = $$('[data-q-pack-help]', root);
  packHelps.forEach((btn) => btn.addEventListener('click', () => {
    const body = document.getElementById(btn.getAttribute('aria-controls'));
    const open = btn.getAttribute('aria-expanded') !== 'true';
    packHelps.forEach((b) => b.setAttribute('aria-expanded', String(open)));
    body.hidden = !open;
  }));

  /* ── 4. 주소 ── */
  const addrBlocks = $$('[data-q-addr]', root);

  /* 주소 검색 (GET /quote/address). 2글자 미만이면 null (결과 창을 열지 않음) */
  async function findAddresses(q) {
    if (PREVIEW) return MOCK_ADDRESSES.filter((a) => a.road.includes(q) || a.jibun.includes(q));
    if (q.length < 2) return null;
    try {
      const res = await fetch(`/quote/address?q=${encodeURIComponent(q)}`);
      const list = res.ok ? await res.json() : [];
      return list.map((a) => ({ road: a.road, jibun: `지번 ${a.jibun}` }));
    } catch (_) {
      return [];
    }
  }

  async function showResults(block, query) {
    const box = $('[data-q-addr-results]', block);
    const q = query.trim();
    const seq = (block.qSeq || 0) + 1;
    block.qSeq = seq;
    if (!q) { box.hidden = true; dimOthers(); return; }
    const found = await findAddresses(q);
    if (block.qSeq !== seq) return; // 더 최근 검색어가 있음
    if (!found) { box.hidden = true; dimOthers(); return; }
    block.qResults = found;
    if (!found.length) {
      const empty = document.createElement('div');
      empty.className = 'q-addr-empty';
      empty.textContent = '검색 결과가 없어요. 다른 주소로 검색해보세요.';
      box.replaceChildren(empty);
    } else {
      box.replaceChildren(...found.map((a) => {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'action q-addr-result';
        btn.dataset.road = a.road;
        const strong = document.createElement('strong');
        const at = a.road.indexOf(q);
        if (at >= 0) {
          const em = document.createElement('em');
          em.textContent = a.road.slice(at, at + q.length);
          strong.append(a.road.slice(0, at), em, a.road.slice(at + q.length));
        } else {
          strong.textContent = a.road;
        }
        const small = document.createElement('small');
        small.textContent = a.jibun;
        btn.append(strong, small);
        return btn;
      }));
    }
    box.hidden = false;
    dimOthers();
  }

  function dimOthers() {
    const openBlock = addrBlocks.find((b) => !$('[data-q-addr-results]', b).hidden);
    addrBlocks.forEach((b) => b.classList.toggle('is-dim', !!openBlock && b !== openBlock && addrBlocks.indexOf(b) > addrBlocks.indexOf(openBlock)));
    addrBlocks.forEach((b) => $('[data-q-addr-search]', b).classList.toggle('is-active', b === openBlock));
  }

  function renderAddr(block) {
    const data = state.addr[block.dataset.qAddr];
    const selected = !!data.sel;
    block.classList.toggle('is-selected', selected);
    $('[data-q-addr-selected]', block).hidden = !selected;
    $('[data-q-addr-detail]', block).hidden = !selected;
    if (selected) {
      $('[data-q-addr-road]', block).textContent = data.sel.road;
      $('[data-q-addr-jibun]', block).textContent = data.sel.jibun;
      const detail = $('[data-q-addr-detail] input', block);
      detail.value = data.detail;
      $('[data-q-addr-detail]', block).classList.toggle('is-filled', !!data.detail.trim());
    }
  }

  function selectAddr(block, road, detail = '') {
    const data = state.addr[block.dataset.qAddr];
    data.sel = (block.qResults || []).concat(MOCK_ADDRESSES).find((a) => a.road === road) || null;
    data.detail = detail;
    $('[data-q-addr-results]', block).hidden = true;
    dimOthers();
    renderAddr(block);
    renderChrome();
  }

  addrBlocks.forEach((block) => {
    const input = $('[data-q-addr-search] input', block);
    input.addEventListener('input', () => {
      clearTimeout(block.qTimer);
      block.qTimer = setTimeout(() => showResults(block, input.value), PREVIEW ? 0 : 250);
    });
    input.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); showResults(block, input.value); } });
    $('[data-q-addr-go]', block).addEventListener('click', () => { showResults(block, input.value); input.focus(); });
    $('[data-q-addr-results]', block).addEventListener('click', (e) => {
      const r = e.target.closest('[data-road]');
      if (!r) return;
      selectAddr(block, r.dataset.road);
      $('[data-q-addr-detail] input', block).focus();
    });
    $('[data-q-addr-reset]', block).addEventListener('click', () => {
      state.addr[block.dataset.qAddr] = { sel: null, detail: '' };
      input.value = '';
      renderAddr(block);
      renderChrome();
      input.focus();
    });
    const detail = $('[data-q-addr-detail] input', block);
    const field = detail.closest('.q-addr-field');
    detail.addEventListener('input', () => {
      state.addr[block.dataset.qAddr].detail = detail.value;
      $('[data-q-addr-detail]', block).classList.toggle('is-filled', !!detail.value.trim());
    });
    detail.addEventListener('blur', () => field.classList.remove('is-active'));
  });

  /* ── 5. 날짜 ── */
  const sameMonth = (y, m, d) => y === d.getFullYear() && m === d.getMonth();
  // 관리자 일정 관리와 연결되는 값: 휴무일(정기 휴무 요일 · 공휴일에 쉬기 · 임시 휴무) · 마감일(그날 확정 예약이 하루 최대 예약만큼 참) → 선택 불가
  // 실제 값은 GET /quote/calendar?month= 로 달마다 받는다. 아래 CLOSE · HOLIDAYS 는 캡처 미리보기용
  // 손 없는 날은 휴무가 아님 — 표시만. 음력 계산 연동 전이라 미리보기에서만 표시
  const CLOSE = { weekdays: [], holiday: true, dates: ['2026-03-10'], full: ['2026-03-13', '2026-03-20'] };
  const HOLIDAYS = ['2026-01-01', '2026-02-16', '2026-02-17', '2026-02-18', '2026-03-01', '2026-03-02', '2026-05-05', '2026-05-24', '2026-05-25', '2026-06-03', '2026-06-06'];
  const NO_MOVE = [7, 8, 17, 18, 27, 28];
  const ymd = (y, m, d) => `${y}-${String(m + 1).padStart(2, '0')}-${String(d).padStart(2, '0')}`;
  const months = {}; // 'yyyy-MM' → { closed, full, holidays } (Set)
  async function loadMonth(y, m) {
    const key = ymd(y, m, 1).slice(0, 7);
    if (months[key]) return;
    months[key] = { closed: new Set(), full: new Set(), holidays: new Set(), loading: true };
    const result = await request(`/quote/calendar?month=${key}`);
    months[key] = result.ok
      ? { closed: new Set(result.closed), full: new Set(result.full), holidays: new Set(result.holidays) }
      : { closed: new Set(), full: new Set(), holidays: new Set(), failed: true };
    if (state.step === 5 && state.view.y === y && state.view.m === m) renderCalendar();
  }
  const dayState = (y, m, d) => {
    const key = ymd(y, m, d);
    if (!PREVIEW) {
      const month = months[key.slice(0, 7)];
      const holiday = !!month && month.holidays.has(key);
      if (!month || month.loading) return { off: '', holiday, wait: true };
      if (month.failed) return { off: '', holiday }; // 못 받았으면 고를 수 있게 두고 제출 때 서버가 확인
      if (month.closed.has(key)) return { off: '휴무', holiday };
      if (month.full.has(key)) return { off: '마감', holiday };
      return { off: '', holiday };
    }
    const wd = new Date(y, m, d).getDay(), holiday = HOLIDAYS.includes(key);
    if (CLOSE.weekdays.includes(wd) || (CLOSE.holiday && holiday) || CLOSE.dates.includes(key)) return { off: '휴무', holiday };
    if (CLOSE.full.includes(key)) return { off: '마감', holiday };
    return { off: '', holiday, noMove: NO_MOVE.includes(d) };
  };

  function renderCalendar() {
    const { y, m } = state.view;
    if (!PREVIEW) loadMonth(y, m);
    $('[data-q-cal-title]', root).textContent = `${y}년 ${m + 1}월`;
    $('[data-q-cal-prev]', root).disabled = y < TODAY.getFullYear() || sameMonth(y, m, TODAY) || (y === TODAY.getFullYear() && m < TODAY.getMonth());
    const first = new Date(y, m, 1).getDay();
    const days = new Date(y, m + 1, 0).getDate();
    const cells = Math.ceil((first + days) / 7) * 7;
    const nodes = [];
    for (let i = 0; i < cells; i += 1) {
      const span = document.createElement('span');
      const d = i - first + 1;
      if (d < 1 || d > days) {
        span.className = 'muted';
        span.innerHTML = '<b class="q-day-num"></b><span class="q-day-mark"></span>'; // 앞뒤 달 날짜는 빈칸 (흐린 숫자 = 고를 수 없는 날 하나만 뜻하게)
        span.setAttribute('aria-hidden', 'true');
      } else {
        // 이사 N일 전까지 확정해야 해서 그 안쪽 날짜는 고를 수 없다 (미리보기는 캡처대로 오늘부터 선택 가능)
        const past = EARLIEST ? new Date(y, m, d) < EARLIEST : sameMonth(y, m, TODAY) && (PREVIEW ? d < TODAY.getDate() : d <= TODAY.getDate());
        const ds = dayState(y, m, d);
        const blocked = past || !!ds.off || !!ds.wait;
        const picked = !blocked && state.date && state.date.y === y && state.date.m === m && state.date.d === d;
        span.className = picked ? 'picked' : blocked ? 'muted' : 'selectable';
        if (ds.holiday || new Date(y, m, d).getDay() === 0) span.classList.add('is-red');
        // 칸 = 숫자 동그라미 + 그 아래 고정된 표시 줄(휴무 · 마감 회색 / 손없음 초록 글자) — 점 대신 글자로 바로 읽히게
        span.innerHTML = `<b class="q-day-num">${d}</b><span class="q-day-mark">${!past && ds.off ? `<small class="q-day-tag">${ds.off}</small>` : !blocked && ds.noMove ? '<small class="q-day-tag is-nomove">손없음</small>' : ''}</span>`;
        if (!past && ds.off) span.setAttribute('aria-label', `${m + 1}월 ${d}일 ${ds.off}`);
        if (!blocked) {
          span.dataset.day = d;
          span.setAttribute('role', 'button');
          span.tabIndex = 0;
          span.setAttribute('aria-label', `${m + 1}월 ${d}일${ds.noMove ? ' 손 없는 날' : ''}`);
          if (picked) span.setAttribute('aria-pressed', 'true');
        }
      }
      nodes.push(span);
    }
    $('[data-q-days]', root).replaceChildren(...nodes);
    const timeRow = $('[data-q-time-row]', root);
    timeRow.hidden = !state.date;
    $('[data-q-time-label]', root).textContent = state.date ? `${dateLabel(state.date)} ${state.time === '상관없음' ? '· 시간 상관없음' : state.time}` : state.time; // 고른 날짜 + 희망 시간대를 함께 확인
  }

  $('[data-q-days]', root).addEventListener('click', (e) => {
    const day = e.target.closest('[data-day]');
    if (!day) return;
    state.date = { y: state.view.y, m: state.view.m, d: Number(day.dataset.day) };
    state.dateUnknown = false;
    renderCalendar();
    renderChrome();
  });
  function moveMonth(delta) {
    const d = new Date(state.view.y, state.view.m + delta, 1);
    state.view = { y: d.getFullYear(), m: d.getMonth() };
    renderCalendar();
  }
  $('[data-q-cal-prev]', root).addEventListener('click', () => moveMonth(-1));
  $('[data-q-cal-next]', root).addEventListener('click', () => moveMonth(1));

  function openTime() {
    const sheet = $('#qTimeSheet');
    $('[data-q-time-title]', sheet).textContent = state.date ? dateLabel(state.date) : '';
    $$('.q-time-slots [data-q-time]', sheet).forEach((b) => b.classList.toggle('active', b.dataset.qTime === state.time));
    open('#qTimeSheet');
  }
  $('[data-q-time-row]', root).addEventListener('click', openTime);
  $('#qTimeSheet').addEventListener('click', (e) => {
    const slot = e.target.closest('[data-q-time]');
    if (!slot) return;
    state.time = slot.dataset.qTime;
    close('#qTimeSheet');
    renderCalendar();
  });

  $('[data-q-skip-date]').addEventListener('click', () => {
    state.dateUnknown = true;
    state.date = null;
    close('#qUnknownSheet');
    go(6);
  });

  /* ── 6. 예상 견적 ── */
  root.addEventListener('click', (e) => {
    const goto = e.target.closest('[data-q-goto]');
    if (goto) go(Number(goto.dataset.qGoto));
  });

  /* ── 하단 버튼 · 뒤로 ── */
  $('[data-q-next]', root).addEventListener('click', async () => {
    if (!canNext() || submitting) return;
    if (state.step === TOTAL) {
      stopVoice();
      // 날짜 미정이면 제출하지 않고 날짜 선택 단계로 (예상 금액은 날짜 없이 볼 수 있어도 요청에는 날짜가 필요)
      if (!PREVIEW && (state.dateUnknown || !state.date)) { state.dateUnknown = false; go(5); return; }
      if (PREVIEW) { location.href = root.dataset.completeUrl || '/quote/complete'; return; }
      // 견적 요청 제출 (POST /quote) — 요청과 견적서 초안이 함께 저장된다
      submitting = true;
      const next = $('[data-q-next]', root);
      next.disabled = true;
      const result = await postJson('/quote', payload());
      submitting = false;
      if (result.ok && result.redirect) { location.replace(result.redirect); return; }   // 제출한 작성 화면은 브라우저 기록에서도 뺀다
      next.disabled = false;
      alert(result.message || '견적 요청을 보내지 못했어요. 다시 시도해 주세요.');
      return;
    }
    go(state.step + 1);
  });
  $('[data-q-back]', root).addEventListener('click', (e) => {
    if (state.step > 1) { e.preventDefault(); go(state.step - 1); return; }
    stopVoice();
    // 1단계: 들어온 화면으로 (js/nav.js). 기록이 없으면 링크(홈)로 이동
    if (window.CodeMoveNav) { e.preventDefault(); CodeMoveNav.back(e.currentTarget.getAttribute('href')); }
  });

  /* ── 쉬운 모드 음성 안내 (Web Speech API) ── */
  const voiceBtn = $('[data-q-voice]', root);
  function renderVoice() {
    voiceBtn.classList.toggle('active', state.voice);
    voiceBtn.setAttribute('aria-pressed', state.voice);
    voiceBtn.setAttribute('aria-label', state.voice ? '음성 안내 끄기' : '음성 안내 켜기');
    $('[data-q-voice-label]', voiceBtn).textContent = state.voice ? '음성 안내 켜짐' : '음성으로 듣기';
    $('span', voiceBtn).hidden = !state.voice;
  }
  function stopVoice() {
    if (window.speechSynthesis) window.speechSynthesis.cancel();
  }
  function speak() {
    if (!state.voice || mode() !== 'easy' || !window.speechSynthesis || typeof SpeechSynthesisUtterance === 'undefined') return;
    stopVoice();
    const text = state.step === 2 && state.analysis === 'done' ? VOICE_GUIDE_DONE : VOICE_GUIDES[state.step - 1];
    const u = new SpeechSynthesisUtterance(text);
    u.lang = 'ko-KR';
    u.rate = 0.88;
    window.speechSynthesis.speak(u);
  }
  voiceBtn.addEventListener('click', () => {
    state.voice = !state.voice;
    renderVoice();
    if (state.voice) speak(); else stopVoice();
  });
  let lastMode = mode();
  document.addEventListener('codemove:mode', () => {
    if (mode() === lastMode) return; // app.js 가 클릭마다 이벤트를 보낼 수 있어 실제 전환만 처리
    lastMode = mode();
    if (lastMode !== 'easy') stopVoice();
    renderChrome();
  });
  window.addEventListener('pagehide', stopVoice);

  /* ── URL 상태로 바로 열기 (?step=&state=) ── */
  function preset(step, st) {
    const view = st === 'unknown' ? { y: 2026, m: 1 } : { y: 2026, m: 2 };
    if (step >= 2 || st === 'uploaded') state.video = '우리집_촬영영상.mp4';
    if (step >= 2) state.analysis = step === 2 && st === 'analyzing' ? 'analyzing' : 'done';
    if (step >= 4 || (step === 3 && st === 'selected')) { state.house = '원룸'; state.pack = '일반포장'; }
    if (step >= 5) {
      state.addr.from = { sel: MOCK_ADDRESSES[0], detail: '301호' };
      state.addr.to = { sel: MOCK_ADDRESSES[3], detail: '' };
    }
    if ((step === 5 && (st === 'picked' || st === 'time')) || (step === 6 && st !== 'undecided')) state.date = { y: 2026, m: 2, d: 18 };
    if (step === 6 && st === 'undecided') state.dateUnknown = true;
    state.view = view;
    state.step = step;
    render();
    addrBlocks.forEach(renderAddr);

    if (step === 2 && st === 'edit') openEdit(2);
    if (step === 2 && st === 'type') { draft = { ...state.items[2] }; draftIndex = 2; openPicker('type'); }
    if (step === 2 && st === 'add') { draft = null; openPicker('add'); }
    if (step === 4) {
      const [from, to] = addrBlocks;
      if (st === 'search' || st === 'noresult') {
        const input = $('[data-q-addr-search] input', from);
        input.value = st === 'search' ? '서울' : '테헤란로 9999';
        showResults(from, input.value);
      }
      if (st === 'done') {
        selectAddr(from, MOCK_ADDRESSES[0].road, '301호');
        selectAddr(to, MOCK_ADDRESSES[3].road);
        $('[data-q-addr-detail] .q-addr-field', to).classList.add('is-active');
      }
    }
    if (step === 5 && st === 'time') openTime();
    if (step === 5 && st === 'unknown') open('#qUnknownSheet');
  }

  state.voice = params.get('voice') === 'on';
  renderVoice();
  if (PREVIEW && Array.isArray(window.QUOTE_AI_PREVIEW)) {
    // 관리자 영상 분석 테스트의 미리보기: 그 실행의 분석 결과로 2단계(품목 확인)를 보여 준다 (제출 · 저장 없음)
    // 부피는 화면용 임시 품목표가 아니라 기준표 값(standardCbm, 품목 줄 합계)으로 보여 준다
    state.items = window.QUOTE_AI_PREVIEW.map((it) => {
      const item = newItem(it.name, it.size, it.count, it.review, it.aiIndex);
      if (it.standardCbm != null && it.count > 0 && SIZE_FACTOR[item.size]) {
        item.sizes = null;
        item.base = Number(it.standardCbm) / (SIZE_FACTOR[item.size] * it.count);
      }
      return item;
    });
    preset(2, '');
  } else if (PREVIEW) {
    preset(Math.min(TOTAL, Math.max(1, parseInt(params.get('step'), 10) || 1)), params.get('state') || '');
  } else if (root.dataset.resumeVideo) {
    // 분석 중 화면을 떠났다가(알림 링크) 돌아옴: 2단계에서 이어서 (서버 세션의 분석 상태를 다시 물음)
    state.video = root.dataset.resumeVideo;
    go(2);
  } else {
    render(); // 실제 요청은 1단계 영상 올리기부터
  }
  speak();
})();
