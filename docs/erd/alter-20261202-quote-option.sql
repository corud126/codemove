-- ============================================================
-- 변경 2026-12-02: 견적 옵션 2종 추가 — 대표님 종이 견적서 양식에 있는 삼성그랑데 · LG워시타워 (선택: 분리 / 설치)
-- 기존 8종(01~08)은 그대로 두고 09 · 10 을 뒤에 붙인다 (홈씨어터 · 에어컨도 유지)
-- 이미 code-data.sql 을 실행한 DB 에만 실행한다 (새로 만드는 DB 는 code-data.sql 에 반영돼 있음). 여러 번 실행해도 같은 결과
-- 체크칸 이름(분리 · 설치)은 애플리케이션(QuoteService.OPTION_CHOICES)에서 관리
-- ============================================================

MERGE INTO TBL_CODE c
USING (SELECT 'QUOTE_OPTION' GROUP_CODE, '09' CODE, '삼성그랑데' CODE_NAME, 9 SORT_ORDER FROM DUAL
       UNION ALL SELECT 'QUOTE_OPTION', '10', 'LG워시타워', 10 FROM DUAL) s
ON (c.GROUP_CODE = s.GROUP_CODE AND c.CODE = s.CODE)
WHEN NOT MATCHED THEN INSERT (GROUP_CODE, CODE, CODE_NAME, USER_NAME, SORT_ORDER) VALUES (s.GROUP_CODE, s.CODE, s.CODE_NAME, NULL, s.SORT_ORDER);

COMMIT;
