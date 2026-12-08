-- 프로필 이미지 (API 15, ADR profile_image/00). 번호는 머지 때 main의 최대 번호 다음으로 바꾼다.
-- FK를 만들고 users에 트리거를 걸 때 users 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

-- upsert가 RETURNING old로 옛 객체 키를 받는다(ADR D7). 18 미만이면 여기서 멈춘다.
DO $$
BEGIN
    IF current_setting('server_version_num')::int < 180000 THEN
        RAISE EXCEPTION '프로필 이미지 표는 PostgreSQL 18 이상이 필요하다(RETURNING old)';
    END IF;
END $$;

CREATE TABLE profile_images (
    user_id    UUID        PRIMARY KEY REFERENCES users (id),
    object_key TEXT        NOT NULL,
    width      SMALLINT    NOT NULL,
    height     SMALLINT    NOT NULL,
    byte_size  INTEGER     NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_profile_images_object_key UNIQUE (object_key)
);

-- 지울 저장소 키. 사용자와 잇지 않는다(탈퇴 뒤에도 남아 객체를 지운다)
CREATE TABLE profile_image_deletions (
    object_key TEXT        PRIMARY KEY,
    due_at     TIMESTAMPTZ NOT NULL,
    attempts   INTEGER     NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ
);

CREATE INDEX ix_profile_image_deletions_due_at ON profile_image_deletions (due_at);
