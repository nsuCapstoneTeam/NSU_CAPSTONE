-- 행사의 장소 주소 venue_address (03 행사 API §3.1·§3.5, ADR event_management/09 결정 6).
-- NULL 허용이고 NULL이 "주소 없음"이다. 이 마이그레이션 전에 만든 행은 NULL이다. 채워 넣지 않는다.
-- 긴 트랜잭션 뒤에 줄을 서서 다른 요청까지 멈추지 않도록 3초 안에 락을 얻지 못하면 실패시킨다(V26과 같다).
SET LOCAL lock_timeout = '3s';

-- 기본값이 없는 NULL 허용 열 추가는 테이블을 다시 쓰지 않는 메타데이터 변경이다. 인덱스는 더하지 않는다(주소로 찾지 않는다).
-- 배포 뒤 문제가 생기면 고쳐서 앞으로 배포하고, 서버는 NSU-257 전으로 되돌리지 않는다(ADR 09 결정 5).
ALTER TABLE events ADD COLUMN venue_address VARCHAR(200);

-- 탈퇴 절차(ADR authentication/02 D4·D8)가 장소 주소도 비운다(ADR event_management/09 결정 7). 머지 시점 main의 가장 최근 정의(V39)를 그대로 두고
-- 행사 UPDATE의 SET에 venue_address = NULL, 다시 실행 조건에 venue_address를 더한 것만 다르다.
-- CREATE OR REPLACE는 함수 설정(search_path)도 새로 정하므로 V39처럼 다시 고정한다.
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
        revision = revision + 1, name = '탈퇴한 회원의 행사', venue = '-', venue_address = NULL, description = '',
        other_conditions = NULL, rehearsal = NULL, stage_size = NULL, microphones = NULL, instruments = NULL,
        idempotency_key = NULL, request_hash = NULL
    WHERE event_partner_id = p_user_id
      AND (deleted_at IS NULL OR description <> '' OR venue <> '-' OR name <> '탈퇴한 회원의 행사'
           OR num_nonnulls(venue_address, other_conditions, rehearsal, stage_size, microphones, instruments,
                          idempotency_key) > 0);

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
