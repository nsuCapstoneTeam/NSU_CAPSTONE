-- 섭외 건: 지원과 섭외 요청 (API 22, ADR offers/00). 번호 37은 임시다(머지 때 맞춘다).
-- FK를 만들고 users에 트리거를 걸 때 users·events 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE offers (
    id               UUID        NOT NULL,
    event_id         UUID        NOT NULL REFERENCES events (id),
    event_partner_id UUID        NOT NULL REFERENCES users (id),
    artist_id        UUID        NOT NULL REFERENCES users (id),
    initiator        VARCHAR(20) NOT NULL,
    status           VARCHAR(20) NOT NULL,
    fee              BIGINT      NOT NULL,
    message          TEXT,
    event_revision   BIGINT      NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL,
    closed_at        TIMESTAMPTZ,
    CONSTRAINT offers_pkey PRIMARY KEY (id),
    CONSTRAINT ck_offers_initiator CHECK (initiator IN ('ARTIST', 'EVENT_PARTNER')),
    CONSTRAINT ck_offers_status CHECK (status IN ('SENT', 'CANCELLED', 'REJECTED')),
    CONSTRAINT ck_offers_fee CHECK (fee BETWEEN 0 AND 1000000000),
    CONSTRAINT ck_offers_message CHECK (message IS NULL OR char_length(message) BETWEEN 1 AND 1000),
    CONSTRAINT ck_offers_event_revision CHECK (event_revision >= 0),
    CONSTRAINT ck_offers_closed_at CHECK ((status = 'SENT') = (closed_at IS NULL)),
    CONSTRAINT ck_offers_parties CHECK (event_partner_id <> artist_id)
);

-- 같은 쌍의 진행 중 섭외 건은 하나(결정 4)
CREATE UNIQUE INDEX offers_one_sent_per_pair
    ON offers (event_id, artist_id) WHERE status = 'SENT';
-- 거절당한 방향으로 다시 보내지 않음(D4-1). 지원은 REPEATABLE READ라 스냅숏 뒤 거절된 행을 앱 쿼리가 못 본다(D7)
CREATE UNIQUE INDEX offers_no_resend_after_rejection
    ON offers (event_id, artist_id, initiator) WHERE status IN ('SENT', 'REJECTED');
-- 등록자 목록과 아티스트 목록의 정렬(D9)
CREATE INDEX offers_event_created_idx ON offers (event_id, created_at DESC, id DESC);
CREATE INDEX offers_artist_created_idx ON offers (artist_id, created_at DESC, id DESC);
-- 등록자 탈퇴 파기와 FK(event_partner_id, D16)
CREATE INDEX offers_event_partner_idx ON offers (event_partner_id);

-- 트리거 함수는 search_path를 고정하고 표를 트리거가 걸린 표의 스키마(TG_TABLE_SCHEMA)로 한정한다.
-- 세션의 search_path나 같은 이름의 임시 표에 기대지 않기 위해서다(V29·V31과 같은 장치).

-- 삽입 가드(결정 15): 두 당사자가 ACTIVE이고 역할이 맞고, 행사가 지워지지 않았고 등록자가 맞고, 새 행이 SENT인지 본다.
-- created_at은 이 트리거가 잠금을 모두 얻은 뒤 정한다. 열 기본값과 now()는 잠금 대기 전 시각이다(결정 22).
-- 지원은 REPEATABLE READ라 앱 쿼리가 스냅숏 뒤 변경을 못 본다. 그래서 최신 값을 보는 이 가드가 마지막 방어선이다(D7).
-- 행사 행은 FOR SHARE다. FK 검사의 FOR KEY SHARE는 행사 쓰기 잠금(FOR NO KEY UPDATE)과 부딪히지 않는다.
-- 잠금 순서는 등록자 users, 아티스트 users, 행사 순서다(D8).
CREATE FUNCTION offers_require_valid_insert() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    partner_ok boolean;
    artist_ok  boolean;
    event_ok   boolean;
BEGIN
    EXECUTE format('SELECT role = ''EVENT_PARTNER'' AND status = ''ACTIVE'' FROM %I.users WHERE id = $1 FOR SHARE',
                   TG_TABLE_SCHEMA)
        INTO partner_ok USING NEW.event_partner_id;
    EXECUTE format('SELECT role = ''ARTIST'' AND status = ''ACTIVE'' FROM %I.users WHERE id = $1 FOR SHARE',
                   TG_TABLE_SCHEMA)
        INTO artist_ok USING NEW.artist_id;
    EXECUTE format('SELECT true FROM %I.events WHERE id = $1 AND event_partner_id = $2 AND deleted_at IS NULL FOR SHARE',
                   TG_TABLE_SCHEMA)
        INTO event_ok USING NEW.event_id, NEW.event_partner_id;
    IF partner_ok IS NOT TRUE OR artist_ok IS NOT TRUE OR event_ok IS NOT TRUE
       OR NEW.status <> 'SENT' OR NEW.closed_at IS NOT NULL THEN
        RAISE EXCEPTION '섭외 건 삽입 가드(offers_insert_guard): 당사자가 ACTIVE이고 역할이 맞아야 하고, 지워지지 않은 행사의 등록자가 보내야 하고, 새 행은 SENT여야 한다'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'offers_insert_guard';
    END IF;
    NEW.created_at := clock_timestamp();
    RETURN NEW;
END $$;

CREATE TRIGGER trg_offers_before_insert
    BEFORE INSERT ON offers
    FOR EACH ROW
    EXECUTE FUNCTION offers_require_valid_insert();

-- 변경 가드(결정 15·21): SENT에서 CANCELLED·REJECTED로만 바뀌고 나머지 열은 그대로다. closed_at은 이 트리거가 정한다(결정 22).
-- 이번 범위의 변경은 이 한 번뿐이라 행 자체가 AUDIT-099의 생성·변경 감사 기록이다(결정 21). users를 잠그지 않는다
CREATE FUNCTION offers_require_valid_update() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF OLD.status <> 'SENT'
       OR NEW.status NOT IN ('CANCELLED', 'REJECTED')
       OR NEW.id IS DISTINCT FROM OLD.id
       OR NEW.event_id IS DISTINCT FROM OLD.event_id
       OR NEW.event_partner_id IS DISTINCT FROM OLD.event_partner_id
       OR NEW.artist_id IS DISTINCT FROM OLD.artist_id
       OR NEW.initiator IS DISTINCT FROM OLD.initiator
       OR NEW.fee IS DISTINCT FROM OLD.fee
       OR NEW.message IS DISTINCT FROM OLD.message
       OR NEW.event_revision IS DISTINCT FROM OLD.event_revision
       OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION '섭외 건 변경 가드(offers_update_guard): SENT에서 CANCELLED·REJECTED로만 바뀌고 나머지 열은 바꿀 수 없다'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'offers_update_guard';
    END IF;
    NEW.closed_at := clock_timestamp();
    RETURN NEW;
END $$;

CREATE TRIGGER trg_offers_before_update
    BEFORE UPDATE ON offers
    FOR EACH ROW
    EXECUTE FUNCTION offers_require_valid_update();

-- 탈퇴 파기(결정 16, authentication/02 D4의 예외). 보낸 쪽과 받은 쪽을 가리지 않고 탈퇴한 사람의 섭외 건을 모두 지운다.
CREATE FUNCTION offers_erase_on_withdrawal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    -- REPEATABLE READ에서는 탈퇴 스냅숏 뒤에 커밋된 섭외 건을 보지 못해 남길 수 있다
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴는 READ COMMITTED에서만 처리한다(섭외 건 파기): %',
            current_setting('transaction_isolation');
    END IF;
    -- 탈퇴끼리 교착하지 않게 모두 같은 순서(id)로 먼저 잠근다. INTO가 없으면 결과를 버리고 모든 행을 잠근다
    EXECUTE format('SELECT 1 FROM %I.offers WHERE event_partner_id = $1 OR artist_id = $1 ORDER BY id FOR UPDATE',
                   TG_TABLE_SCHEMA)
        USING NEW.id;
    EXECUTE format('DELETE FROM %I.offers WHERE event_partner_id = $1 OR artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_users_erase_offers_on_withdrawal
    AFTER UPDATE OF status ON users
    FOR EACH ROW
    WHEN (NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN')
    EXECUTE FUNCTION offers_erase_on_withdrawal();
