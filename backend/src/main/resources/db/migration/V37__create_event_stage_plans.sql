-- 행사 무대 도면 (API 20, ADR event_stage_plan/00).
-- FK를 만들고 events에 트리거를 걸 때 events 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

-- upsert가 RETURNING old로 옛 객체 키를 받는다. 18 미만이면 여기서 멈춘다.
DO $$
BEGIN
    IF current_setting('server_version_num')::int < 180000 THEN
        RAISE EXCEPTION '무대 도면 표는 PostgreSQL 18 이상이 필요하다(RETURNING old)';
    END IF;
END $$;

CREATE TABLE event_stage_plans (
    event_id   UUID        PRIMARY KEY REFERENCES events (id) ON DELETE CASCADE,
    object_key TEXT        NOT NULL,
    byte_size  INTEGER     NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_event_stage_plans_object_key UNIQUE (object_key),
    CONSTRAINT ck_event_stage_plans_object_key
        CHECK (object_key ~ '^private/event-stage-plans/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    CONSTRAINT ck_event_stage_plans_byte_size CHECK (byte_size BETWEEN 1 AND 10485760)
);

-- 지울 저장소 키. 행사와 잇지 않는다(행사를 지운 뒤에도 남아 객체를 지운다)
CREATE TABLE event_stage_plan_deletions (
    object_key TEXT        PRIMARY KEY,
    due_at     TIMESTAMPTZ NOT NULL,
    attempts   INTEGER     NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT ck_event_stage_plan_deletions_object_key
        CHECK (object_key ~ '^private/event-stage-plans/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    CONSTRAINT ck_event_stage_plan_deletions_attempts CHECK (attempts >= 0)
);

CREATE INDEX ix_event_stage_plan_deletions_due_at ON event_stage_plan_deletions (due_at);

-- 트리거 함수는 search_path를 고정하고 표를 트리거가 걸린 표의 스키마(TG_TABLE_SCHEMA)로 한정한다(V11·V29와 같은 장치).

-- 저장(upsert 포함)은 지우지 않은 행사에만. 행사 삭제 UPDATE와 순서를 정하려고 events를 FOR SHARE로 읽는다
CREATE FUNCTION event_stage_plans_require_live_event() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    live_id UUID;
BEGIN
    EXECUTE format('SELECT id FROM %I.events WHERE id = $1 AND deleted_at IS NULL FOR SHARE', TG_TABLE_SCHEMA)
        INTO live_id USING NEW.event_id;
    IF live_id IS NULL THEN
        RAISE EXCEPTION '지운 행사에는 무대 도면을 저장하지 않는다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_event_stage_plans_require_live_event
    BEFORE INSERT ON event_stage_plans
    FOR EACH ROW EXECUTE FUNCTION event_stage_plans_require_live_event();

-- 행사 검사는 INSERT에만 있으므로 행사를 바꾸는 UPDATE는 막는다
CREATE FUNCTION event_stage_plans_keep_event() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF NEW.event_id <> OLD.event_id THEN
        RAISE EXCEPTION '무대 도면의 행사는 바꿀 수 없다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_event_stage_plans_keep_event
    BEFORE UPDATE OF event_id ON event_stage_plans
    FOR EACH ROW EXECUTE FUNCTION event_stage_plans_keep_event();

-- 도면 행이 지워지거나(지우기, 행사 삭제, CASCADE) 키가 바뀌면 옛 키를 대기열에 넣는다
CREATE FUNCTION event_stage_plans_enqueue_old_object() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    EXECUTE format('INSERT INTO %I.event_stage_plan_deletions (object_key, due_at) VALUES ($1, now())'
                   ' ON CONFLICT (object_key) DO NOTHING', TG_TABLE_SCHEMA)
        USING OLD.object_key;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_event_stage_plans_enqueue_on_delete
    AFTER DELETE ON event_stage_plans
    FOR EACH ROW EXECUTE FUNCTION event_stage_plans_enqueue_old_object();

CREATE TRIGGER trg_event_stage_plans_enqueue_on_replace
    AFTER UPDATE OF object_key ON event_stage_plans
    FOR EACH ROW
    WHEN (OLD.object_key IS DISTINCT FROM NEW.object_key)
    EXECUTE FUNCTION event_stage_plans_enqueue_old_object();

-- 행사 소프트 삭제(D7): 같은 트랜잭션에서 도면 행을 지운다. 키는 위 트리거가 대기열에 넣는다
CREATE FUNCTION event_stage_plans_erase_on_event_delete() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    -- REPEATABLE READ에서는 삭제 스냅숏 뒤에 커밋된 도면 행을 보지 못해 남길 수 있다
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '행사 삭제는 READ COMMITTED에서만 처리한다(무대 도면 파기): %',
            current_setting('transaction_isolation');
    END IF;
    EXECUTE format('DELETE FROM %I.event_stage_plans WHERE event_id = $1', TG_TABLE_SCHEMA) USING NEW.id;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_events_erase_stage_plan_on_delete
    AFTER UPDATE OF deleted_at ON events
    FOR EACH ROW
    WHEN (OLD.deleted_at IS NULL AND NEW.deleted_at IS NOT NULL)
    EXECUTE FUNCTION event_stage_plans_erase_on_event_delete();
