-- ============================================================
-- 변경 2026-12-08: 알림 세부 종류 18 영상 분석 완료 (공유 DB 에 16 상태 변경 · 17 데이터 삭제가 이미 있어 18) (견적 요청 영상 AI 분석이 끝나면 회원에게, 분석 중 화면을 떠나도 돌아올 수 있게)
-- 이미 code-data.sql 을 실행한 DB 에만 실행한다. 여러 번 실행해도 같은 결과
-- 분류 · 아이콘은 애플리케이션(NotificationDetail.ANALYSIS_DONE: 내 이사 · estimate)
-- ============================================================

MERGE INTO TBL_CODE c
USING (SELECT 'NTF_DETAIL' GROUP_CODE, '18' CODE, '영상 분석' CODE_NAME, '영상 분석 완료' USER_NAME, 18 SORT_ORDER FROM DUAL) s
ON (c.GROUP_CODE = s.GROUP_CODE AND c.CODE = s.CODE)
WHEN NOT MATCHED THEN INSERT (GROUP_CODE, CODE, CODE_NAME, USER_NAME, SORT_ORDER) VALUES (s.GROUP_CODE, s.CODE, s.CODE_NAME, s.USER_NAME, s.SORT_ORDER);

COMMIT;
