-- 즉시 추천의 재생 기록 (API 02 §8.6, ADR recommendation_generation/04 D7, NSU-219)
-- 출처 값 INSTANT_RECOMMENDATION을 더하고, 그 출처의 행은 추천 결과 칸을 비워 쓰게 한다.
-- ALTER TABLE은 audio_url_issuances에 ACCESS EXCLUSIVE 잠금을 잡고, 새 CHECK를 확인하려고 표를 한 번 읽는다(재생 기록만 있어 작다).
-- 3초 안에 잠금을 못 얻으면 마이그레이션을 실패시켜 뒤따르는 요청이 줄을 서지 않게 한다(V25 선례).
-- 앱을 되돌릴 때는 V42를 남긴다. 이전 버전은 EVENT_RECOMMENDATION만 쓰고 그 행은 새 CHECK를 통과한다.
-- 롤백: 즉시 추천 행은 권리 신고 때 누가 주소를 받았는지 확인하는 근거라 지우지 않는다.
--   두 CHECK를 V25의 식으로 되돌리는 것은 SELECT count(*) FROM audio_url_issuances WHERE source = 'INSTANT_RECOMMENDATION'이 0일 때만 한다.
SET LOCAL lock_timeout = '3s';

ALTER TABLE audio_url_issuances
    DROP CONSTRAINT ck_audio_url_issuances_source,
    ADD CONSTRAINT ck_audio_url_issuances_source
        CHECK (source IN ('EVENT_RECOMMENDATION', 'INSTANT_RECOMMENDATION')),
    ADD CONSTRAINT ck_audio_url_issuances_instant_result
        CHECK (source <> 'INSTANT_RECOMMENDATION' OR recommendation_result_id IS NULL);
