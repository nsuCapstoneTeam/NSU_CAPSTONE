-- 추천 결과 (API 02 §4, ADR recommendation_generation/00 §9, NSU-63)
-- 새 표 둘만 만든다. events, users, music을 참조하는 FK는 참조 표에 SHARE ROW EXCLUSIVE 잠금을 잠깐 잡는다.
-- 3초 안에 못 얻으면 마이그레이션을 실패시켜 뒤따르는 요청이 줄을 서지 않게 한다.
-- 앱을 되돌릴 때는 두 표를 남긴다. 이전 버전은 두 표를 읽거나 쓰지 않는다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE recommendation_results (
    id                  UUID                     PRIMARY KEY,
    event_id            UUID                     NOT NULL REFERENCES events (id),
    requested_by        UUID                     NOT NULL REFERENCES users (id),
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    event_type          VARCHAR(32)              NOT NULL,
    genres              VARCHAR(32)[]            NOT NULL,
    mood                VARCHAR(32),
    tempo               VARCHAR(32),
    vocal               VARCHAR(32),
    keyphrase           VARCHAR(1000)            NOT NULL,
    mapping_version     INTEGER                  NOT NULL,
    result_version      VARCHAR(64),
    event_fingerprint   CHAR(64)                 NOT NULL,
    fingerprint_version SMALLINT                 NOT NULL,
    CONSTRAINT ck_recommendation_results_event_type CHECK (event_type IN (
        'UNIVERSITY_FESTIVAL', 'CAMPUS_EVENT', 'LOCAL_FESTIVAL', 'CORPORATE_EVENT',
        'CONCERT', 'SMALL_VENUE', 'WEDDING', 'OTHER'
    )),
    CONSTRAINT ck_recommendation_results_genres CHECK (
        cardinality(genres) BETWEEN 1 AND 3
        AND genres <@ ARRAY[
            'POP', 'BALLAD', 'ROCK', 'HIPHOP', 'RNB_SOUL',
            'JAZZ', 'ELECTRONIC', 'ACOUSTIC', 'CLASSICAL', 'TROT'
        ]::VARCHAR(32)[]
    ),
    CONSTRAINT ck_recommendation_results_genres_distinct CHECK (
        array_ndims(genres) = 1
        AND array_lower(genres, 1) = 1
        AND (cardinality(genres) < 2 OR genres[1] <> genres[2])
        AND (cardinality(genres) < 3 OR (genres[1] <> genres[3] AND genres[2] <> genres[3]))
    ),
    CONSTRAINT ck_recommendation_results_mood CHECK (
        mood IS NULL OR mood IN ('ENERGETIC', 'CHEERFUL', 'EMOTIONAL', 'CALM', 'ROMANTIC', 'GRAND')
    ),
    CONSTRAINT ck_recommendation_results_tempo CHECK (tempo IS NULL OR tempo IN ('SLOW', 'MEDIUM', 'FAST')),
    CONSTRAINT ck_recommendation_results_vocal CHECK (
        vocal IS NULL OR vocal IN ('INSTRUMENTAL', 'WITH_VOCALS', 'MALE_VOCALS', 'FEMALE_VOCALS')
    ),
    CONSTRAINT ck_recommendation_results_mapping_version CHECK (mapping_version >= 1),
    -- AI를 부르지 않은 결과(통과한 곡 없음)는 NULL이다.
    CONSTRAINT ck_recommendation_results_result_version CHECK (result_version ~ '^[A-Za-z0-9._-]{1,64}$'),
    CONSTRAINT ck_recommendation_results_event_fingerprint CHECK (event_fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_recommendation_results_fingerprint_version CHECK (fingerprint_version >= 1)
);

CREATE INDEX idx_recommendation_results_event_latest
    ON recommendation_results (event_id, created_at DESC, id DESC);
CREATE INDEX idx_recommendation_results_requester ON recommendation_results (requested_by, created_at);

CREATE TABLE recommendation_result_items (
    result_id         UUID             NOT NULL REFERENCES recommendation_results (id),
    rank              INTEGER          NOT NULL,
    -- 곡은 지워도 행이 남는다(deleted_at). 그래서 ON DELETE를 두지 않는다.
    music_id          UUID             NOT NULL REFERENCES music (id),
    audio_revision    BIGINT           NOT NULL,
    -- 반올림 전 값이다(02 §2.4). NaN과 Infinity도 거절한다.
    music_similarity  DOUBLE PRECISION NOT NULL,
    passed_conditions VARCHAR(32)[]    NOT NULL,
    PRIMARY KEY (result_id, rank),
    CONSTRAINT uk_recommendation_result_items_music UNIQUE (result_id, music_id),
    CONSTRAINT ck_recommendation_result_items_rank CHECK (rank >= 1),
    CONSTRAINT ck_recommendation_result_items_audio_revision CHECK (audio_revision >= 1),
    CONSTRAINT ck_recommendation_result_items_music_similarity CHECK (music_similarity BETWEEN 0 AND 100),
    CONSTRAINT ck_recommendation_result_items_passed_conditions CHECK (
        passed_conditions <@ ARRAY[
            'ACCOUNT_ACTIVE', 'COPYRIGHT_SATISFIED', 'SCHEDULE_AVAILABLE',
            'REGION_REACHABLE', 'BUDGET_WITHIN_RANGE', 'PERFORMANCE_TYPE_MATCHED'
        ]::VARCHAR(32)[]
    )
);
