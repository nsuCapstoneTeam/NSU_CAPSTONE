-- 곡 업로드와 저작권 등록 정보 (API 04, ADR music_upload/04 §4, NSU-89)
-- users를 참조하는 FK는 users에 SHARE ROW EXCLUSIVE 잠금을 잡는다.
-- 가입을 오래 막지 않도록 잠금 대기를 3초로 둔다(V7·V15와 같은 이유).
SET LOCAL lock_timeout = '3s';

-- 곡의 대조 기록이 남의 본인확인을 가리키지 못하게 하는 복합 FK의 대상(V15와 같은 패턴)
ALTER TABLE identity_verifications
    ADD CONSTRAINT uk_identity_verifications_id_user_id UNIQUE (id, user_id);

CREATE TABLE music (
    id                                    UUID                     PRIMARY KEY,
    artist_id                             UUID                     NOT NULL,
    title                                 VARCHAR(100)             NOT NULL,
    is_cover                              BOOLEAN,
    is_own_composition                    BOOLEAN,
    has_third_party_rights                BOOLEAN,
    is_collectively_managed               BOOLEAN,
    rights_basis                          VARCHAR(32)              NOT NULL,
    rights_warranty_version               VARCHAR(64),
    rights_warranted_at                   TIMESTAMP WITH TIME ZONE,
    upload_sha256                         BYTEA                    NOT NULL,
    audio_revision                        BIGINT                   NOT NULL,
    registration_number                   VARCHAR(30),
    registration_matched_at               TIMESTAMP WITH TIME ZONE,
    registration_identity_verification_id UUID,
    registration_certificate_key          VARCHAR(255),
    registration_registry                 VARCHAR(32),
    suspended_at                          TIMESTAMP WITH TIME ZONE,
    deleted_at                            TIMESTAMP WITH TIME ZONE,
    created_at                            TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_music_artist FOREIGN KEY (artist_id) REFERENCES users (id),
    -- 음원 revision과 이용허락서가 (곡, 소유자)를 함께 가리키는 대상
    CONSTRAINT uk_music_id_artist_id UNIQUE (id, artist_id),
    -- 등록 칸이 NULL이면 검사하지 않는다(MATCH SIMPLE)
    CONSTRAINT fk_music_registration_identity_owner
        FOREIGN KEY (registration_identity_verification_id, artist_id) REFERENCES identity_verifications (id, user_id),
    CONSTRAINT ck_music_rights_basis CHECK (rights_basis IN ('DECLARED', 'VERIFIED', 'DEMO_SEED')),
    -- 시연 시드 곡은 아무도 하지 않은 신고·동의를 남기지 않는다(ADR §9)
    CONSTRAINT ck_music_declarations_by_basis CHECK (
        num_nonnulls(is_cover, is_own_composition, has_third_party_rights, is_collectively_managed,
                     rights_warranty_version, rights_warranted_at)
            = CASE WHEN rights_basis = 'DEMO_SEED' THEN 0 ELSE 6 END
    ),
    -- 등록 칸 다섯이 있으면 대조를 통과한 곡이다. 불리언을 따로 두지 않는다
    CONSTRAINT ck_music_registration_all_or_none CHECK (
        num_nonnulls(registration_number, registration_matched_at, registration_identity_verification_id,
                     registration_certificate_key, registration_registry) IN (0, 5)
    ),
    CONSTRAINT ck_music_registration_registry CHECK (registration_registry IN ('DEMO', 'COPYRIGHT_COMMISSION')),
    CONSTRAINT ck_music_registration_certificate_key
        CHECK (registration_certificate_key LIKE 'private/rights-evidence/%'),
    CONSTRAINT uk_music_registration_certificate_key UNIQUE (registration_certificate_key),
    CONSTRAINT ck_music_upload_sha256 CHECK (octet_length(upload_sha256) = 32),
    CONSTRAINT ck_music_audio_revision CHECK (audio_revision >= 1)
);

-- 같은 파일 재업로드의 최종 방어선. 곡 수 세기도 이 인덱스를 탄다
CREATE UNIQUE INDEX uk_music_artist_upload_sha256 ON music (artist_id, upload_sha256) WHERE deleted_at IS NULL;

-- 한 아티스트의 곡 둘이 같은 등록번호를 쓰지 못한다
CREATE UNIQUE INDEX uk_music_artist_registration_number
    ON music (artist_id, registration_number)
    WHERE deleted_at IS NULL AND registration_number IS NOT NULL;

CREATE TABLE music_audio_revisions (
    music_id          UUID                     NOT NULL,
    artist_id         UUID                     NOT NULL,
    audio_revision    BIGINT                   NOT NULL,
    object_key        VARCHAR(255)             NOT NULL,
    audio_format      VARCHAR(8)               NOT NULL,
    size_bytes        BIGINT                   NOT NULL,
    sha256            BYTEA                    NOT NULL,
    duration_micros   BIGINT                   NOT NULL,
    processing_status VARCHAR(16)              NOT NULL,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_music_audio_revisions PRIMARY KEY (music_id, audio_revision),
    CONSTRAINT fk_music_audio_revisions_music_owner FOREIGN KEY (music_id, artist_id) REFERENCES music (id, artist_id),
    CONSTRAINT uk_music_audio_revisions_object_key UNIQUE (object_key),
    CONSTRAINT ck_music_audio_revisions_object_key CHECK (object_key LIKE 'private/ai-samples/%'),
    CONSTRAINT ck_music_audio_revisions_format CHECK (audio_format IN ('MP3')),
    CONSTRAINT ck_music_audio_revisions_size CHECK (size_bytes BETWEEN 1 AND 10485760),
    CONSTRAINT ck_music_audio_revisions_sha256 CHECK (octet_length(sha256) = 32),
    CONSTRAINT ck_music_audio_revisions_revision CHECK (audio_revision >= 1),
    CONSTRAINT ck_music_audio_revisions_duration CHECK (duration_micros >= 1),
    CONSTRAINT ck_music_audio_revisions_status CHECK (processing_status IN ('PROCESSING', 'ACTIVE', 'FAILED'))
);

-- 추천 후보와 재생이 쓰는 ACTIVE revision은 곡마다 하나다(서버 협의 015 결정 3-9)
CREATE UNIQUE INDEX uk_music_audio_revisions_active ON music_audio_revisions (music_id)
    WHERE processing_status = 'ACTIVE';

CREATE TABLE music_rights_licenses (
    id         UUID                     PRIMARY KEY,
    music_id   UUID                     NOT NULL,
    artist_id  UUID                     NOT NULL,
    object_key VARCHAR(255)             NOT NULL,
    format     VARCHAR(8)               NOT NULL,
    size_bytes BIGINT                   NOT NULL,
    sha256     BYTEA                    NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_music_rights_licenses_music_owner FOREIGN KEY (music_id, artist_id) REFERENCES music (id, artist_id),
    CONSTRAINT uk_music_rights_licenses_object_key UNIQUE (object_key),
    CONSTRAINT ck_music_rights_licenses_object_key CHECK (object_key LIKE 'private/rights-evidence/%'),
    CONSTRAINT ck_music_rights_licenses_format CHECK (format IN ('PDF', 'JPEG', 'PNG')),
    CONSTRAINT ck_music_rights_licenses_size CHECK (size_bytes BETWEEN 1 AND 5242880),
    CONSTRAINT ck_music_rights_licenses_sha256 CHECK (octet_length(sha256) = 32)
);

CREATE INDEX idx_music_rights_licenses_music_id ON music_rights_licenses (music_id);
