-- 섭외 건: 지원과 섭외 요청 (API 22, ADR offers/00).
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

-- 탈퇴 절차 withdraw_account()를 다시 만든다(V38 본문 그대로, ELSE 가지에 섭외 건 파기만 더했다. 결정 16).
-- 상태 트리거가 돌지 않고 WITHDRAWN이 된 계정에 남은 섭외 건도 이미 탈퇴한 계정으로 다시 부르면 지운다.
-- 바로 앞 마이그레이션(V38)이 더한 증빙 확인 희망 항목 정리 줄을 지우지 않도록 V38의 함수를 기준으로 쓴다.
-- CREATE OR REPLACE는 함수의 SET 설정을 지우므로 V36의 search_path 고정을 아래에서 다시 건다.
CREATE OR REPLACE FUNCTION withdraw_account(p_user_id UUID) RETURNS TEXT
LANGUAGE plpgsql
AS $$
DECLARE
    v_status TEXT;
BEGIN
    -- 높은 격리 수준에서는 잠금을 기다리는 동안 커밋된 행을 보지 못해 남길 수 있다
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴는 READ COMMITTED 트랜잭션에서만 처리한다: %', current_setting('transaction_isolation')
            USING ERRCODE = 'invalid_transaction_state';
    END IF;
    -- 부른 쪽이 상한을 정하지 않았으면 잠금을 끝없이 기다리지 않는다
    IF current_setting('lock_timeout') = '0' THEN
        SET LOCAL lock_timeout = '5s';
    END IF;

    SELECT status INTO v_status FROM users WHERE id = p_user_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;

    -- 식별 정보 대체(D1). 원래 값에서 파생하지 않고, '@'가 없어 가입에서 쓸 수 없는 값이다.
    -- 상태가 바뀔 때 아티스트 프로필·재생 기록·프로필 이미지·관심 아티스트·섭외 건 트리거(V11·V25·V29·V31·V39)가 함께 돈다.
    IF v_status <> 'WITHDRAWN' THEN
        UPDATE users
        SET status = 'WITHDRAWN', email = 'withdrawn:' || id, phone = 'WITHDRAWN', password_hash = NULL,
            updated_at = now()
        WHERE id = p_user_id;
    ELSE
        UPDATE users
        SET email = 'withdrawn:' || id, phone = 'WITHDRAWN', password_hash = NULL, updated_at = now()
        WHERE id = p_user_id AND (email <> 'withdrawn:' || id OR phone <> 'WITHDRAWN' OR password_hash IS NOT NULL);
        -- 상태만 바꾼 계정(운영자가 직접 바꾼 경우 등, 백업 복원): 상태 트리거(V11·V25·V29·V31·V39)가 돌지 않았으므로 그 표의 잔여물을
        -- 여기서 같은 방식으로 치운다. 관심 아티스트는 V31 트리거와 같이 모든 행을 정렬된 순서로 먼저 잠근다.
        WITH erased AS (DELETE FROM profile_images WHERE user_id = p_user_id RETURNING object_key)
        INSERT INTO profile_image_deletions (object_key, due_at)
        SELECT object_key, now() FROM erased
        ON CONFLICT (object_key) DO NOTHING;
        DELETE FROM artist_profiles WHERE user_id = p_user_id;
        DELETE FROM audio_url_issuances WHERE user_id = p_user_id;
        -- 섭외 건(결정 16): V39 트리거 offers_erase_on_withdrawal과 같은 조건·같은 잠금 순서(id)로 먼저 잠그고 지운다.
        -- 상태 트리거 순서와 같게 관심 아티스트보다 먼저 한다(두 표가 같은 두 당사자를 가리켜 거꾸로 잠그면 교착한다).
        PERFORM 1 FROM offers WHERE event_partner_id = p_user_id OR artist_id = p_user_id ORDER BY id FOR UPDATE;
        DELETE FROM offers WHERE event_partner_id = p_user_id OR artist_id = p_user_id;
        PERFORM 1 FROM saved_artists WHERE event_partner_id = p_user_id OR artist_id = p_user_id
        ORDER BY event_partner_id, artist_id FOR UPDATE;
        DELETE FROM saved_artists WHERE event_partner_id = p_user_id OR artist_id = p_user_id;
        DELETE FROM evidence_verification_wishes WHERE artist_id = p_user_id;
    END IF;

    DELETE FROM oauth_accounts WHERE user_id = p_user_id;
    DELETE FROM user_terms_agreements WHERE user_id = p_user_id;
    DELETE FROM event_partner_profiles WHERE user_id = p_user_id;
    DELETE FROM artist_schedules WHERE user_id = p_user_id;

    -- 외부 계정(D6). 작업물은 FK cascade로 지워진다
    PERFORM pg_advisory_xact_lock(hashtextextended('extacct:' || p_user_id, 0));
    DELETE FROM external_accounts WHERE artist_id = p_user_id;
    DELETE FROM external_account_audit_events WHERE artist_id = p_user_id;

    -- 증빙(D5). 운영자의 기록·취소 SQL과 같은 잠금을 항목 이름 순서로 잡는다
    PERFORM pg_advisory_xact_lock(hashtextextended('evidence_verification:' || p_user_id || ':' || t.type, 0))
    FROM unnest(ARRAY['BUSINESS_REGISTRATION', 'OFFICIAL_ACTIVITY', 'PERFORMANCE_PARTICIPATION']) AS t(type);
    DELETE FROM evidence_verifications WHERE artist_id = p_user_id;
    DELETE FROM evidence_verification_audit_events WHERE artist_id = p_user_id;

    -- 곡(D2). 후보와 재생에서는 바로 빠지고, 파일은 정리 작업이 지운다
    PERFORM pg_advisory_xact_lock(hashtextextended('music:' || p_user_id, 0));
    UPDATE music
    SET deleted_at = now(), deleted_reason = 'ACCOUNT_WITHDRAWN', audio_revision = audio_revision + 1,
        registration_identity_verification_id = NULL
    WHERE artist_id = p_user_id AND deleted_at IS NULL;
    UPDATE music SET registration_identity_verification_id = NULL
    WHERE artist_id = p_user_id AND registration_identity_verification_id IS NOT NULL;

    -- 본인확인: 기록을 먼저, 기록이 참조한 시도를 다음에
    DELETE FROM identity_verifications WHERE user_id = p_user_id;
    DELETE FROM identity_verification_attempts WHERE user_id = p_user_id;

    -- AI 분석 동의(ADR ai_recommendation_optin/00)
    PERFORM pg_advisory_xact_lock(hashtextextended('ai_analysis_consent:' || p_user_id, 0));
    DELETE FROM ai_analysis_consents WHERE artist_id = p_user_id;
    DELETE FROM ai_recommendation_revisions WHERE artist_id = p_user_id;

    -- 행사(D8): 소프트 삭제하고 개인정보가 들어갈 수 있는 칸을 비운다. 구조화 값은 남긴다
    UPDATE events
    SET deleted_at = COALESCE(deleted_at, now()), updated_at = GREATEST(now(), created_at),
        revision = revision + 1, name = '탈퇴한 회원의 행사', venue = '-', description = '',
        other_conditions = NULL, rehearsal = NULL, stage_size = NULL, microphones = NULL, instruments = NULL,
        idempotency_key = NULL, request_hash = NULL
    WHERE event_partner_id = p_user_id
      AND (deleted_at IS NULL OR description <> '' OR venue <> '-' OR name <> '탈퇴한 회원의 행사'
           OR num_nonnulls(other_conditions, rehearsal, stage_size, microphones, instruments, idempotency_key) > 0);

    -- 댓글과 게시글은 행을 남기고 내용을 비운다. 답글과 목록 위치는 그대로다
    UPDATE event_comments SET body = NULL, edited_at = NULL, deleted_at = now()
    WHERE author_id = p_user_id AND deleted_at IS NULL;
    UPDATE board_posts SET title = NULL, body = NULL, request_hash = NULL, deleted_at = now()
    WHERE author_id = p_user_id AND deleted_at IS NULL;

    RETURN CASE WHEN v_status = 'WITHDRAWN' THEN 'ALREADY_WITHDRAWN' ELSE 'WITHDRAWN' END;
END $$;

-- CREATE OR REPLACE는 함수 설정(proconfig)을 지우므로 V36과 같은 방식으로 search_path를 다시 고정한다
DO $$
BEGIN
    EXECUTE format('ALTER FUNCTION %I.withdraw_account(uuid) SET search_path = pg_catalog, %I, pg_temp',
                   current_schema(), current_schema());
END $$;
