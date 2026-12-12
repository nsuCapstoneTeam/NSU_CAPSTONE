-- 회원 탈퇴 파기 절차 (ADR authentication/02, NSU-167).
-- ALTER TABLE과 트리거 생성이 다른 요청을 오래 막지 않게 잠금 대기를 3초로 둔다(V19·V32와 같은 이유).
SET LOCAL lock_timeout = '3s';

-- 작성자의 댓글을 찾는 인덱스(ADR event_comments/00)
CREATE INDEX idx_event_comments_author ON event_comments (author_id);

-- 탈퇴한 계정은 되살리지 않는다(D1). 증빙 감사 사건 수를 지우는 것(D5)도 이 전제 위에 있다.
CREATE FUNCTION users_keep_withdrawn() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    RAISE EXCEPTION '탈퇴한 계정의 상태는 바꿀 수 없다: %', OLD.id
        USING ERRCODE = 'check_violation';
END $$;

CREATE TRIGGER trg_users_keep_withdrawn
    BEFORE UPDATE OF status ON users
    FOR EACH ROW
    WHEN (OLD.status = 'WITHDRAWN' AND NEW.status IS DISTINCT FROM 'WITHDRAWN')
    EXECUTE FUNCTION users_keep_withdrawn();

-- 탈퇴 절차(D4). 사용자 API와 운영자 runbook이 이 함수 하나를 부른다. 부른 트랜잭션 안에서 모두 처리하고, 실패하면 함께 롤백된다.
-- 반환: WITHDRAWN(이번에 전환), ALREADY_WITHDRAWN(이미 탈퇴. 남은 데이터가 있으면 지운다), NOT_FOUND
--
-- 잠금 순서: users 행 → 각 표(필요한 곳은 쓰기 경로·runbook과 같은 advisory lock 뒤).
-- 상태를 먼저 바꿔야 그사이 커밋된 쓰기를 뒤의 문장이 보고 지우고, 늦은 쓰기는 거절된다.
-- CREATE TABLE로 회원 데이터를 더하는 마이그레이션은 이 함수(또는 V31처럼 자기 트리거)에 파기를 더한다.
CREATE FUNCTION withdraw_account(p_user_id UUID) RETURNS TEXT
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

-- 부른 세션의 search_path나 같은 이름의 임시 표에 기대지 않게, 마이그레이션한 스키마로 고정하고 pg_temp를 뒤에 둔다
DO $$
BEGIN
    EXECUTE format('ALTER FUNCTION %I.withdraw_account(uuid) SET search_path = pg_catalog, %I, pg_temp',
                   current_schema(), current_schema());
END $$;

-- 곡 표의 ACCESS EXCLUSIVE 잠금은 트랜잭션이 끝날 때까지 가므로, 제약 검증이 걸리는 이 문장을 마지막에 둬 곡 조회·쓰기가 기다리는 시간을 줄인다.
-- 탈퇴가 지운 곡의 사유를 더한다. 파일은 삭제한 곡의 정리 작업이 지운다(ADR music_upload/09).
-- 본인확인 기록을 지우려면 곡의 참조를 비워야 한다. 나머지 등록 칸은 정리 작업이 등록증 키를 보도록 남기므로,
-- 삭제한 곡에 한해 본인확인 참조만 빈 상태를 허용한다.
ALTER TABLE music
    DROP CONSTRAINT ck_music_deleted_reason,
    ADD CONSTRAINT ck_music_deleted_reason
        CHECK (deleted_reason IN ('AI_INPUT_REJECTED', 'ARTIST_DELETED', 'ACCOUNT_WITHDRAWN')),
    DROP CONSTRAINT ck_music_registration_all_or_none,
    ADD CONSTRAINT ck_music_registration_all_or_none CHECK (
        num_nonnulls(registration_number, registration_matched_at, registration_identity_verification_id,
                     registration_certificate_key, registration_registry) IN (0, 5)
        OR (deleted_at IS NOT NULL AND registration_identity_verification_id IS NULL
            AND num_nonnulls(registration_number, registration_matched_at, registration_certificate_key,
                             registration_registry) = 4)
    );
