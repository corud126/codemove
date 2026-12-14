/*
 * 관리자 목록 검색 규칙 (견적 · 예약 · 회원 · 회원 선택이 같이 씀) — 입력하는 동안 바로 맞는 줄이 보이게 한다
 *  name(이름, 검색어)    치는 중인 글자도 맞춘다: 홍ㄱ · 홍기 → 홍길동 / 잇 → 이서준 / 초성 ㅎㄱㄷ → 홍길동
 *  date(YY.MM.DD, 검색어) 겹치는 숫자: 26 · 0325 · 25 · 20260325 · 3.25 · 3월 25일 · 2025년 11월
 *  digits(값, 검색어)    번호에 겹치는 숫자 (두 자리부터). 모두 같은 앞자리 010 은 처음부터 칠 때만 비교한다
 */
window.AdminSearch = (function () {
  const CHO = [...'ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ'];
  const JUNG = ['ㅏ', 'ㅐ', 'ㅑ', 'ㅒ', 'ㅓ', 'ㅔ', 'ㅕ', 'ㅖ', 'ㅗ', 'ㅗㅏ', 'ㅗㅐ', 'ㅗㅣ', 'ㅛ', 'ㅜ', 'ㅜㅓ', 'ㅜㅔ', 'ㅜㅣ', 'ㅠ', 'ㅡ', 'ㅡㅣ', 'ㅣ'];
  const JONG = ['', 'ㄱ', 'ㄲ', 'ㄱㅅ', 'ㄴ', 'ㄴㅈ', 'ㄴㅎ', 'ㄷ', 'ㄹ', 'ㄹㄱ', 'ㄹㅁ', 'ㄹㅂ', 'ㄹㅅ', 'ㄹㅌ', 'ㄹㅍ', 'ㄹㅎ', 'ㅁ', 'ㅂ', 'ㅂㅅ', 'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ'];
  const code = (c) => c.charCodeAt(0) - 0xac00;
  const isSyllable = (c) => code(c) >= 0 && code(c) <= 11171;
  const keys = (c) => (isSyllable(c) ? CHO[Math.floor(code(c) / 588)] + JUNG[Math.floor((code(c) % 588) / 28)] + JONG[code(c) % 28] : c);
  const cho = (c) => (isSyllable(c) ? CHO[Math.floor(code(c) / 588)] : c);
  const clean = (v) => String(v || '').toLowerCase().replace(/[\sㆍᆢ]/g, '');   // 천지인 자판의 점(ㆍ)은 치는 중이라 뺀다
  const onlyDigits = (v) => String(v || '').replace(/\D/g, '');

  function name(value, query) {
    const v = [...clean(value)];
    const q = clean(query);
    if (!q) return true;
    if (v.map(cho).join('').includes(q)) return true;
    const typed = [...q].map(keys).join('');
    return v.some((_, i) => v.slice(i).map(keys).join('').startsWith(typed));   // 글자 첫 자리부터 비교
  }

  function date(value, query) {
    const text = query.replace(/년|월/g, '.').replace(/일/g, '').trim();
    if (!/\d/.test(text) || !/^[\d.\s/-]+$/.test(text)) return false;
    const [y, m, d] = String(value || '').split('.');
    if (!d) return false;
    if (/^\d+$/.test(text)) return `20${y}${m}${d}`.includes(text);

    const parts = text.split(/[.\s/-]+/).filter(Boolean);
    const typing = !/[.\s/-]$/.test(text);   // 마지막 칸을 아직 입력 중이면 앞부분만 맞아도 통과
    const field = { y, m, d };
    const fits = (f, p, last) => {
      if (f === 'y' && p.length > 2) return p.length === 4 ? y === p.slice(2) : `20${y}`.startsWith(p);
      if (last && typing && p.length === 1) return field[f] === `0${p}` || field[f].startsWith(p);
      return field[f] === p.padStart(2, '0');
    };
    const forms = /년/.test(query) ? [['y', 'm', 'd']] : /월/.test(query) ? [['m', 'd']] : [['y', 'm', 'd'], ['m', 'd']];
    return forms.some((form) => parts.length <= form.length && parts.every((p, i) => fits(form[i], p, i === parts.length - 1)));
  }

  function digits(value, query) {
    if (!/^[\d\s-]+$/.test(query)) return false;
    const v = onlyDigits(value);
    const q = onlyDigits(query);
    return q.length >= 2 && (v.startsWith(q) || v.replace(/^010/, '').includes(q));
  }

  return { name, date, digits };
})();
