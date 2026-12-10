-- AI 등록 시도 기록 표와 PROCESSING 찾기용 부분 인덱스(NSU-63 PR-B). V19 표의 칸·CHECK는 바꾸지 않는다
SET LOCAL lock_timeout = '3s';

CREATE TABLE music_audio_registrations (
    music_id                  UUID                     NOT NULL,
    audio_revision            BIGINT                   NOT NULL,
    attempts                  INTEGER                  NOT NULL,   -- 연이은 backoff 연기 수. backoff 계산에만 쓴다
    next_attempt_at           TIMESTAMP WITH TIME ZONE NOT NULL,   -- 이 행을 다음에 만질 수 있는 시각(등록·통지 공용)
    lease_token               UUID,
    lease_until               TIMESTAMP WITH TIME ZONE,
    generation_profile_sha256 BYTEA,                               -- 019 §2 제안 필드. 연기 중에는 조회용, ACTIVE 뒤에는 ready를 확정한 응답의 값(§10)
    ai_busy_until             TIMESTAMP WITH TIME ZONE,            -- 이 시각까지 AI에서 추론이 계속될 수 있다(§5)
    ai_verdict                TEXT,                                -- 적용 전에 기록한 AI 확정 판정(§7 0). 알림 라벨도 여기서 나온다
    ai_verdict_reason         TEXT,                                -- 판정의 AI reason(패턴을 통과한 값만, 아니면 NULL → 알림 "기타")
    active_notified_at        TIMESTAMP WITH TIME ZONE,            -- 020 통지 성공 시각
    stuck_alerted_at          TIMESTAMP WITH TIME ZONE,            -- stuck 알림에 센 시각(곡마다 한 번)
    created_at                TIMESTAMP WITH TIME ZONE NOT NULL,   -- 행을 만든 시각(첫 점유나 stuck 알림). 판정에 쓰지 않는다
    updated_at                TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_music_audio_registrations PRIMARY KEY (music_id, audio_revision),
    CONSTRAINT fk_music_audio_registrations_revision FOREIGN KEY (music_id, audio_revision)
        REFERENCES music_audio_revisions (music_id, audio_revision) ON DELETE CASCADE,
    CONSTRAINT ck_music_audio_registrations_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_music_audio_registrations_lease CHECK ((lease_token IS NULL) = (lease_until IS NULL)),
    CONSTRAINT ck_music_audio_registrations_profile
        CHECK (generation_profile_sha256 IS NULL OR octet_length(generation_profile_sha256) = 32),
    CONSTRAINT ck_music_audio_registrations_verdict
        CHECK (ai_verdict IS NULL OR ai_verdict IN ('INPUT_REJECTED', 'SOURCE_CONFLICT', 'AI_DELETED', 'FAILED_FINAL')),
    -- reason은 판정이 있을 때만, 패턴을 통과한 값만 둔다(NULL 구멍 없이)
    CONSTRAINT ck_music_audio_registrations_verdict_reason
        CHECK (ai_verdict_reason IS NULL OR (ai_verdict IS NOT NULL AND ai_verdict_reason ~ '^[a-z0-9_]{1,64}$')),
    -- profile 없이 "통지 완료"가 될 수 없다
    CONSTRAINT ck_music_audio_registrations_notified
        CHECK (active_notified_at IS NULL OR generation_profile_sha256 IS NOT NULL)
);

-- 통지 대기 찾기
CREATE INDEX idx_music_audio_registrations_notify_due ON music_audio_registrations (next_attempt_at)
    WHERE active_notified_at IS NULL AND generation_profile_sha256 IS NOT NULL;

-- 등록 대기 찾기. PROCESSING 행은 늘 소수라 작은 부분 인덱스다
CREATE INDEX idx_music_audio_revisions_processing ON music_audio_revisions (created_at)
    WHERE processing_status = 'PROCESSING';
