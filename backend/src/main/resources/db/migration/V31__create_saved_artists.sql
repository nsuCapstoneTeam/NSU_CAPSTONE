-- 관심 아티스트 (API 18, ADR saved_artists/00).
-- FK를 만들고 users에 트리거를 걸 때 users 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE saved_artists (
    event_partner_id UUID        NOT NULL REFERENCES users (id),
    artist_id        UUID        NOT NULL REFERENCES users (id),
    saved_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT saved_artists_pkey PRIMARY KEY (event_partner_id, artist_id)
);

-- 목록: 정렬과 같은 순서(00 §5)
CREATE INDEX saved_artists_event_partner_saved_at_idx
    ON saved_artists (event_partner_id, saved_at DESC, artist_id DESC);
-- 아티스트 탈퇴 파기와 FK(artist_id)
CREATE INDEX saved_artists_artist_id_idx
    ON saved_artists (artist_id, event_partner_id);

-- 트리거 함수는 search_path를 고정하고 표를 트리거가 걸린 표의 스키마(TG_TABLE_SCHEMA)로 한정한다.
-- 세션의 search_path나 같은 이름의 임시 표에 기대지 않기 위해서다(V29와 같은 장치).

-- 삽입 가드: ACTIVE EVENT_PARTNER → ACTIVE ARTIST 쌍만. 잠금 순서는 EVENT_PARTNER, 아티스트
CREATE FUNCTION saved_artists_require_active_pair() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    partner_ok boolean;
    artist_ok  boolean;
BEGIN
    EXECUTE format('SELECT role = ''EVENT_PARTNER'' AND status = ''ACTIVE'' FROM %I.users WHERE id = $1 FOR SHARE',
                   TG_TABLE_SCHEMA)
        INTO partner_ok USING NEW.event_partner_id;
    EXECUTE format('SELECT role = ''ARTIST'' AND status = ''ACTIVE'' FROM %I.users WHERE id = $1 FOR SHARE',
                   TG_TABLE_SCHEMA)
        INTO artist_ok USING NEW.artist_id;
    IF partner_ok IS NOT TRUE OR artist_ok IS NOT TRUE THEN
        RAISE EXCEPTION '관심 아티스트는 ACTIVE EVENT_PARTNER가 ACTIVE ARTIST에게만 저장한다'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_saved_artists_before_insert
    BEFORE INSERT ON saved_artists
    FOR EACH ROW
    EXECUTE FUNCTION saved_artists_require_active_pair();

-- 쌍 고정: 가드는 INSERT에만 있으므로 쌍을 바꾸는 UPDATE는 막는다. users를 잠그지 않는다
CREATE FUNCTION saved_artists_keep_pair() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    RAISE EXCEPTION '관심 아티스트 행의 EVENT_PARTNER와 아티스트는 바꿀 수 없다'
        USING ERRCODE = 'check_violation';
END $$;

CREATE TRIGGER trg_saved_artists_fixed_pair
    BEFORE UPDATE OF event_partner_id, artist_id ON saved_artists
    FOR EACH ROW
    WHEN (OLD.event_partner_id IS DISTINCT FROM NEW.event_partner_id
          OR OLD.artist_id IS DISTINCT FROM NEW.artist_id)
    EXECUTE FUNCTION saved_artists_keep_pair();

-- 탈퇴 파기(authentication/02 D4의 예외, ADR D11). 저장한 쪽과 저장된 쪽을 함께 지운다
CREATE FUNCTION saved_artists_erase_on_withdrawal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    -- REPEATABLE READ에서는 탈퇴 스냅숏 뒤에 커밋된 저장 행을 보지 못해 남길 수 있다
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴는 READ COMMITTED에서만 처리한다(관심 아티스트 파기): %',
            current_setting('transaction_isolation');
    END IF;
    -- 탈퇴끼리 교착하지 않게 모두 같은 순서로 먼저 잠근다(ADR D11-2). INTO가 없으면 결과를 버리고 모든 행을 잠근다
    EXECUTE format('SELECT 1 FROM %I.saved_artists WHERE event_partner_id = $1 OR artist_id = $1'
                   ' ORDER BY event_partner_id, artist_id FOR UPDATE', TG_TABLE_SCHEMA)
        USING NEW.id;
    EXECUTE format('DELETE FROM %I.saved_artists WHERE event_partner_id = $1 OR artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_users_erase_saved_artists_on_withdrawal
    AFTER UPDATE OF status ON users
    FOR EACH ROW
    WHEN (NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN')
    EXECUTE FUNCTION saved_artists_erase_on_withdrawal();
