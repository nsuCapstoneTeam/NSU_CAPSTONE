-- 재생 기록 (API 02 §2.5, ADR recommendation_generation/03 D7, NSU-87)
-- 새 표와 users의 탈퇴 트리거를 만든다. FK와 트리거는 참조 표(users, music, recommendation_result_items)에 SHARE ROW EXCLUSIVE 잠금을 잠깐 잡는다.
-- 3초 안에 못 얻으면 마이그레이션을 실패시켜 뒤따르는 요청이 줄을 서지 않게 한다(V20 선례).
-- 앱을 되돌릴 때는 표와 트리거를 남긴다. 이전 버전은 이 표를 읽거나 쓰지 않고, 탈퇴 삭제는 트리거라 이전 버전에서도 걸린다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE audio_url_issuances (
    id                       UUID                     PRIMARY KEY,
    source                   VARCHAR(32)              NOT NULL,
    user_id                  UUID                     NOT NULL REFERENCES users (id),
    recommendation_result_id UUID,
    music_id                 UUID                     NOT NULL REFERENCES music (id),
    audio_revision           BIGINT                   NOT NULL,
    issued_at                TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at               TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_audio_url_issuances_result_item FOREIGN KEY (recommendation_result_id, music_id)
        REFERENCES recommendation_result_items (result_id, music_id),
    CONSTRAINT ck_audio_url_issuances_source CHECK (source IN ('EVENT_RECOMMENDATION')),
    CONSTRAINT ck_audio_url_issuances_event_result CHECK (
        source <> 'EVENT_RECOMMENDATION' OR recommendation_result_id IS NOT NULL
    ),
    CONSTRAINT ck_audio_url_issuances_audio_revision CHECK (audio_revision >= 1),
    CONSTRAINT ck_audio_url_issuances_expiry CHECK (expires_at > issued_at)
);

-- 탈퇴 삭제(D9)와 회원별 조회
CREATE INDEX idx_audio_url_issuances_user ON audio_url_issuances (user_id, issued_at);
-- 곡별 조회(권리 신고 대응 때 그 곡의 주소를 받은 회원 찾기). 곡은 소프트 삭제라 FK 검사에는 쓰이지 않는다
CREATE INDEX idx_audio_url_issuances_music ON audio_url_issuances (music_id, issued_at);
