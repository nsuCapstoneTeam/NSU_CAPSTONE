-- 증빙 확인 희망 항목 (API 21, ADR artist_trust_architecture/11 D47).
-- FK를 만들고 users에 트리거를 걸 때 users 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE evidence_verification_wishes (
    artist_id         UUID        NOT NULL REFERENCES users (id),
    verification_type VARCHAR(32) NOT NULL,
    wished_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT evidence_verification_wishes_pkey PRIMARY KEY (artist_id, verification_type),
    -- 운영자 확인 대상 세 항목(V12와 같은 값). 값을 바꿀 때 VerificationType·앱 검사와 같은 PR에서 고친다
    CONSTRAINT ck_evidence_verification_wishes_type
        CHECK (verification_type IN ('BUSINESS_REGISTRATION', 'PERFORMANCE_PARTICIPATION', 'OFFICIAL_ACTIVITY'))
);
-- 인덱스를 따로 두지 않는다. 기본 키가 artist_id로 시작해 목록·삭제·탈퇴 파기·FK 검사를 모두 덮는다

-- 트리거 함수는 search_path를 고정하고 표를 트리거가 걸린 표의 스키마(TG_TABLE_SCHEMA)로 한정한다(V29·V31과 같은 장치).

-- 삽입 가드: ACTIVE ARTIST만
CREATE FUNCTION evidence_verification_wishes_require_active_artist() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    artist_ok boolean;
BEGIN
    EXECUTE format('SELECT role = ''ARTIST'' AND status = ''ACTIVE'' FROM %I.users WHERE id = $1 FOR SHARE',
                   TG_TABLE_SCHEMA)
        INTO artist_ok USING NEW.artist_id;
    IF artist_ok IS NOT TRUE THEN
        RAISE EXCEPTION '증빙 확인 희망 항목은 ACTIVE ARTIST만 저장한다'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_evidence_verification_wishes_before_insert
    BEFORE INSERT ON evidence_verification_wishes
    FOR EACH ROW
    EXECUTE FUNCTION evidence_verification_wishes_require_active_artist();

-- 키 고정: 가드는 INSERT에만 있으므로 키 두 열(아티스트, 항목)을 바꾸는 UPDATE는 막는다.
-- 그래서 새 (아티스트, 항목) 조합은 모두 INSERT로만 생기고 삽입 가드를 지난다. users를 잠그지 않는다
CREATE FUNCTION evidence_verification_wishes_keep_key() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    RAISE EXCEPTION '증빙 확인 희망 항목의 아티스트와 항목은 바꿀 수 없다'
        USING ERRCODE = 'check_violation';
END $$;

CREATE TRIGGER trg_evidence_verification_wishes_fixed_key
    BEFORE UPDATE OF artist_id, verification_type ON evidence_verification_wishes
    FOR EACH ROW
    WHEN (OLD.artist_id IS DISTINCT FROM NEW.artist_id
          OR OLD.verification_type IS DISTINCT FROM NEW.verification_type)
    EXECUTE FUNCTION evidence_verification_wishes_keep_key();

-- 탈퇴 파기(ADR D47 9번). 행마다 주인이 한 명이라 V31처럼 미리 잠그지 않는다
CREATE FUNCTION evidence_verification_wishes_erase_on_withdrawal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    -- REPEATABLE READ에서는 탈퇴 스냅숏 뒤에 커밋된 희망 항목을 보지 못해 남길 수 있다
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴는 READ COMMITTED에서만 처리한다(증빙 확인 희망 항목 파기): %',
            current_setting('transaction_isolation');
    END IF;
    EXECUTE format('DELETE FROM %I.evidence_verification_wishes WHERE artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_users_erase_evidence_verification_wishes_on_withdrawal
    AFTER UPDATE OF status ON users
    FOR EACH ROW
    WHEN (NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN')
    EXECUTE FUNCTION evidence_verification_wishes_erase_on_withdrawal();

-- 탈퇴 파기 절차(V36 withdraw_account)에 희망 항목 정리를 더한다(ADR D47 9번). 이미 WITHDRAWN인 계정에서 상태 트리거가 돌지 않았을 때
-- 남은 행을 같은 호출에서 지운다. 한 줄만 더했고 나머지는 V36 본문 그대로다.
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
    -- 상태가 바뀔 때 아티스트 프로필·재생 기록·프로필 이미지·관심 아티스트 트리거(V11·V25·V29·V31)가 함께 돈다.
    IF v_status <> 'WITHDRAWN' THEN
        UPDATE users
        SET status = 'WITHDRAWN', email = 'withdrawn:' || id, phone = 'WITHDRAWN', password_hash = NULL,
            updated_at = now()
        WHERE id = p_user_id;
    ELSE
        UPDATE users
        SET email = 'withdrawn:' || id, phone = 'WITHDRAWN', password_hash = NULL, updated_at = now()
        WHERE id = p_user_id AND (email <> 'withdrawn:' || id OR phone <> 'WITHDRAWN' OR password_hash IS NOT NULL);
        -- 상태만 바꾼 계정(운영자가 직접 바꾼 경우 등, 백업 복원): 상태 트리거(V11·V25·V29·V31)가 돌지 않았으므로 그 표의 잔여물을
        -- 여기서 같은 방식으로 치운다. 관심 아티스트는 V31 트리거와 같이 모든 행을 정렬된 순서로 먼저 잠근다.
        WITH erased AS (DELETE FROM profile_images WHERE user_id = p_user_id RETURNING object_key)
        INSERT INTO profile_image_deletions (object_key, due_at)
        SELECT object_key, now() FROM erased
        ON CONFLICT (object_key) DO NOTHING;
        DELETE FROM artist_profiles WHERE user_id = p_user_id;
        DELETE FROM audio_url_issuances WHERE user_id = p_user_id;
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
