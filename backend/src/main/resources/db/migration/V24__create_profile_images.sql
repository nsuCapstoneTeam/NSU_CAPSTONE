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
    CONSTRAINT uq_profile_images_object_key UNIQUE (object_key),
    CONSTRAINT ck_profile_images_object_key
        CHECK (object_key ~ '^private/profile-images/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    CONSTRAINT ck_profile_images_width CHECK (width BETWEEN 1 AND 512),
    CONSTRAINT ck_profile_images_height CHECK (height BETWEEN 1 AND 512),
    CONSTRAINT ck_profile_images_byte_size CHECK (byte_size BETWEEN 1 AND 1048576)
);

-- 지울 저장소 키. 사용자와 잇지 않는다(탈퇴 뒤에도 남아 객체를 지운다)
CREATE TABLE profile_image_deletions (
    object_key TEXT        PRIMARY KEY,
    due_at     TIMESTAMPTZ NOT NULL,
    attempts   INTEGER     NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT ck_profile_image_deletions_object_key
        CHECK (object_key ~ '^private/profile-images/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    CONSTRAINT ck_profile_image_deletions_attempts CHECK (attempts >= 0)
);

CREATE INDEX ix_profile_image_deletions_due_at ON profile_image_deletions (due_at);

-- 트리거 함수는 search_path를 고정하고 표를 트리거가 걸린 표의 스키마(TG_TABLE_SCHEMA)로 한정한다.
-- 탈퇴를 실행한 세션의 search_path나 같은 이름의 임시 표에 기대지 않기 위해서다(V11과 같은 장치).

-- 저장(upsert 포함)은 ACTIVE 회원만. 탈퇴 UPDATE와 순서를 정하려고 users를 FOR SHARE로 읽는다
CREATE FUNCTION profile_images_require_active_owner() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    owner_id UUID;
BEGIN
    EXECUTE format('SELECT id FROM %I.users WHERE id = $1 AND status = ''ACTIVE'' FOR SHARE', TG_TABLE_SCHEMA)
        INTO owner_id USING NEW.user_id;
    IF owner_id IS NULL THEN
        RAISE EXCEPTION '활성 회원만 프로필 이미지를 저장한다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_profile_images_require_active_owner
    BEFORE INSERT ON profile_images
    FOR EACH ROW EXECUTE FUNCTION profile_images_require_active_owner();

-- ACTIVE 검사는 INSERT에만 있으므로 주인을 바꾸는 UPDATE는 막는다
CREATE FUNCTION profile_images_keep_owner() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF NEW.user_id <> OLD.user_id THEN
        RAISE EXCEPTION '프로필 이미지의 주인은 바꿀 수 없다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_profile_images_keep_owner
    BEFORE UPDATE OF user_id ON profile_images
    FOR EACH ROW EXECUTE FUNCTION profile_images_keep_owner();

-- 탈퇴(D9): 같은 트랜잭션에서 행을 지우고 키를 대기열에 넣는다
CREATE FUNCTION profile_images_erase_on_withdrawal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    erased TEXT;
BEGIN
    -- REPEATABLE READ에서는 탈퇴 스냅숏 뒤에 커밋된 업로드 행을 보지 못해 남길 수 있다
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴는 READ COMMITTED에서만 처리한다(프로필 이미지 파기): %',
            current_setting('transaction_isolation');
    END IF;
    EXECUTE format('DELETE FROM %I.profile_images WHERE user_id = $1 RETURNING object_key', TG_TABLE_SCHEMA)
        INTO erased USING NEW.id;
    IF erased IS NOT NULL THEN
        EXECUTE format('INSERT INTO %I.profile_image_deletions (object_key, due_at) VALUES ($1, now())'
                       ' ON CONFLICT (object_key) DO NOTHING', TG_TABLE_SCHEMA)
            USING erased;
    END IF;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_users_erase_profile_image_on_withdrawal
    AFTER UPDATE OF status ON users
    FOR EACH ROW
    WHEN (NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN')
    EXECUTE FUNCTION profile_images_erase_on_withdrawal();
