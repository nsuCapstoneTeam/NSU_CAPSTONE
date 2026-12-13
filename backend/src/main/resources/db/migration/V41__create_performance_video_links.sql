-- 공연 영상 링크 (17 공연 영상 링크 API §5, ADR external_links/01).
-- 한 행이 링크 하나다. artist_id가 users.id를 참조한다. FK에 ON DELETE를 두지 않는다.
-- 원래 주소는 저장하지 않는다. 응답 url은 서버가 platform·video_id·vimeo_hash로 만든다(ADR 4번).

-- FK를 만들 때 users에 SHARE ROW EXCLUSIVE 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

-- 등록 번호(ADR 15번)의 전용 시퀀스. 삽입 가드가 아티스트별 잠금을 잡은 뒤에 번호를 받는다.
CREATE SEQUENCE performance_video_links_seq;

CREATE TABLE performance_video_links (
    id         UUID        PRIMARY KEY,
    -- 등록 번호(ADR 15번): 같은 영상 제외의 순서. 삽입 가드가 잠금 뒤 performance_video_links_seq에서 매긴다(넣은 값은 덮어씀).
    -- 표 복원은 가드를 끄고 백업 행의 번호를 옮긴 뒤 시퀀스를 올린다.
    seq        BIGINT      NOT NULL,
    artist_id  UUID        NOT NULL REFERENCES users (id),
    platform   TEXT        NOT NULL,
    video_id   TEXT        NOT NULL,
    vimeo_hash TEXT,
    title      VARCHAR(60) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    -- 같은 아티스트의 같은 영상은 하나다. 목록·개수·탈퇴 삭제·FK가 이 색인의 앞 칸(artist_id)을 쓴다.
    CONSTRAINT uq_performance_video_links_video UNIQUE (artist_id, platform, video_id),
    CONSTRAINT ck_performance_video_links_platform CHECK (platform IN ('YOUTUBE', 'VIMEO')),
    -- 화면의 \w는 ASCII다. DB 정규식의 \w는 로캘에 따라 다른 글자를 포함할 수 있어 집합을 적는다.
    CONSTRAINT ck_performance_video_links_video_id CHECK (
        (platform = 'YOUTUBE' AND video_id ~ '^[A-Za-z0-9_-]{11}$')
        OR (platform = 'VIMEO' AND video_id ~ '^[0-9]{6,12}$')
    ),
    CONSTRAINT ck_performance_video_links_vimeo_hash CHECK (
        vimeo_hash IS NULL OR (platform = 'VIMEO' AND vimeo_hash ~ '^[0-9a-f]{6,20}$')
    ),
    -- 제목은 앱이 앞뒤에서 지우는 글자(UserText.spacing)가 아닌 글자를 하나 이상 담는다(V13 ck_artist_schedules_title과 같은 식).
    CONSTRAINT ck_performance_video_links_title CHECK (
        title ~ '[^\u0009-\u000D\u001C-\u0020\u00A0\u1680\u2000-\u200B\u2028\u2029\u202F\u205F\u2060\u3000\uFEFF]'
    )
);
-- shortcut: (platform, video_id) 색인이 없어 runbook의 영상 ID 조회는 표 전체를 읽는다. 행이 10만 개를 넘으면 색인을 더한다.

-- 트리거 함수는 search_path를 고정하고 표를 트리거가 걸린 표의 스키마(TG_TABLE_SCHEMA)로 한정한다.
-- 운영자 세션의 search_path나 같은 이름의 임시 표에 기대지 않기 위해서다(V11·V29와 같은 장치).

-- 새 행은 ACTIVE ARTIST만, 아티스트당 10개까지 받는다(ADR 6·7번). 운영자 SQL처럼 앱을 거치지 않는 경로도 막는다.
CREATE FUNCTION performance_video_links_insert_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    owner_id UUID;
    link_count BIGINT;
BEGIN
    -- 세기는 잠금 뒤의 새 스냅숏에 기댄다. 높은 격리 수준은 앞 트랜잭션의 행을 놓치므로 거절한다(V13과 같다).
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '공연 영상 링크 추가는 READ COMMITTED에서만 처리한다: %',
            current_setting('transaction_isolation')
            USING ERRCODE = 'invalid_transaction_state';
    END IF;
    -- 탈퇴 UPDATE와 순서를 정하려고 users를 FOR SHARE로 읽는다.
    EXECUTE format('SELECT id FROM %I.users WHERE id = $1 AND role = ''ARTIST'' AND status = ''ACTIVE'' FOR SHARE',
                   TG_TABLE_SCHEMA)
        INTO owner_id USING NEW.artist_id;
    IF owner_id IS NULL THEN
        RAISE EXCEPTION '활성 아티스트만 공연 영상 링크를 추가한다'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'ck_performance_video_links_active_artist';
    END IF;
    -- 키는 앱(PerformanceVideoLinkRepository.lockArtist)의 아티스트별 잠금과 같아야 한다.
    PERFORM pg_advisory_xact_lock(hashtextextended('performance_video_links:' || NEW.artist_id::text, 0));
    -- 등록 번호는 잠금 뒤에 매긴다(15번 불변식 (1)). 기본값(identity)은 잠금 전에 정해져 기다린 INSERT가 더 작은 번호를 받는다.
    NEW.seq := nextval(format('%I.performance_video_links_seq', TG_TABLE_SCHEMA));
    EXECUTE format('SELECT count(*) FROM %I.performance_video_links WHERE artist_id = $1', TG_TABLE_SCHEMA)
        INTO link_count USING NEW.artist_id;
    IF link_count >= 10 THEN
        RAISE EXCEPTION '공연 영상 링크는 아티스트당 10개까지다'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'ck_performance_video_links_limit';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_performance_video_links_insert_guard
    BEFORE INSERT ON performance_video_links
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_insert_guard();

-- 가드는 INSERT에만 있으므로 식별 칸을 바꾸는 UPDATE는 막는다(15번 복원 전제). 바꿀 수 있는 칸은 제목과 Vimeo 해시뿐이다.
CREATE FUNCTION performance_video_links_keep_owner() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF (NEW.id, NEW.artist_id, NEW.platform, NEW.video_id, NEW.seq, NEW.created_at)
       IS DISTINCT FROM (OLD.id, OLD.artist_id, OLD.platform, OLD.video_id, OLD.seq, OLD.created_at) THEN
        RAISE EXCEPTION '공연 영상 링크의 주인, 영상, 등록 번호, 추가 시각은 바꿀 수 없다. 지우고 다시 넣는다'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_performance_video_links_keep_owner
    BEFORE UPDATE ON performance_video_links
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_keep_owner();

-- 탈퇴(ADR 7번): users.status가 WITHDRAWN이 되는 UPDATE의 같은 트랜잭션에서 그 사용자의 행을 지운다.
CREATE FUNCTION performance_video_links_erase_on_withdrawal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    -- REPEATABLE READ에서는 탈퇴 스냅숏 뒤에 커밋된 행을 보지 못해 남길 수 있다.
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴는 READ COMMITTED에서만 처리한다(공연 영상 링크 파기): %',
            current_setting('transaction_isolation');
    END IF;
    EXECUTE format('DELETE FROM %I.performance_video_links WHERE artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    -- 그 아티스트를 대상으로 한 신고 처리 기록도 지운다. 대상을 비운 기록은 아티스트를 가리키지 않아 남긴다.
    EXECUTE format('DELETE FROM %I.performance_video_link_takedowns WHERE artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    -- 지운 링크 기록은 소유 아티스트가 있다. 위 링크 삭제로 새로 생긴 기록까지 지워야 하므로 링크 삭제 뒤에 한다.
    EXECUTE format('DELETE FROM %I.performance_video_link_deletions WHERE artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_users_erase_performance_video_links_on_withdrawal
    AFTER UPDATE OF status ON users
    FOR EACH ROW
    WHEN (NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN')
    EXECUTE FUNCTION performance_video_links_erase_on_withdrawal();

-- 탈퇴 절차(ADR authentication/02 D4·D8, external_links/01 7번)가 상태만 바뀐 계정의 공연 영상 링크 표 셋도 치운다. 정상 탈퇴는 위 트리거가 지운다.
-- V40 정의를 그대로 두고 이미 탈퇴한 계정 분기(ELSE) 끝에 DELETE 세 문장만 더했고, 상태 트리거 목록 주석에 V41을 더했을 뿐 다르지 않다.
-- CREATE OR REPLACE는 함수 설정(search_path)도 새로 정하므로 V40처럼 다시 고정한다.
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
    -- 상태가 바뀔 때 아티스트 프로필·재생 기록·프로필 이미지·관심 아티스트·섭외 건 트리거(V11·V25·V29·V31·V39·V41)가 함께 돈다.
    IF v_status <> 'WITHDRAWN' THEN
        UPDATE users
        SET status = 'WITHDRAWN', email = 'withdrawn:' || id, phone = 'WITHDRAWN', password_hash = NULL,
            updated_at = now()
        WHERE id = p_user_id;
    ELSE
        UPDATE users
        SET email = 'withdrawn:' || id, phone = 'WITHDRAWN', password_hash = NULL, updated_at = now()
        WHERE id = p_user_id AND (email <> 'withdrawn:' || id OR phone <> 'WITHDRAWN' OR password_hash IS NOT NULL);
        -- 상태만 바꾼 계정(운영자가 직접 바꾼 경우 등, 백업 복원): 상태 트리거(V11·V25·V29·V31·V39·V41)가 돌지 않았으므로 그 표의 잔여물을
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
        -- 공연 영상 링크 표 셋(ADR external_links/01 7번): V41 트리거 trg_users_erase_performance_video_links_on_withdrawal과 같은 순서다.
        -- 링크를 지우면 지운 링크 기록이 생기므로 그 기록은 마지막에 지운다.
        DELETE FROM performance_video_links WHERE artist_id = p_user_id;
        DELETE FROM performance_video_link_takedowns WHERE artist_id = p_user_id;
        DELETE FROM performance_video_link_deletions WHERE artist_id = p_user_id;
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

-- 지운 링크 기록(ADR 15번): 표만 백업에서 되돌릴 때 (id, 소유 아티스트)가 같은 행, 같은 아티스트가 그 행을 추가한 뒤 같은 영상을 지운 행을 옮기지 않는다.
-- 제목은 담지 않는다. 앱의 0행 삭제는 요청한 아티스트로 기록하고 영상을 모르므로 platform·video_id가 NULL이다.
-- 그래서 다른 아티스트가 남의 링크 id를 지워도 그 아티스트의 행은 제외되지 않는다.
-- 탈퇴한 사용자의 기록은 탈퇴 함수가 지우므로 외래키는 두지 않는다.
CREATE TABLE performance_video_link_deletions (
    id         UUID        NOT NULL,
    artist_id  UUID        NOT NULL,
    platform   TEXT,
    video_id   TEXT,
    link_seq   BIGINT,
    deleted_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (id, artist_id),
    CHECK ((platform IS NULL) = (video_id IS NULL) AND (platform IS NULL) = (link_seq IS NULL))
);
-- 35일 정리가 만료된 기록만 찾는 색인이다. 없으면 삭제마다 이 표 전체를 읽는다.
CREATE INDEX idx_performance_video_link_deletions_deleted_at
    ON performance_video_link_deletions (deleted_at);
-- 탈퇴 트리거가 artist_id로 찾는다. 0행 기록은 링크 상한으로 묶이지 않아 쌓이므로 색인이 없으면 탈퇴마다 표 전체를 읽는다.
CREATE INDEX idx_performance_video_link_deletions_artist_id
    ON performance_video_link_deletions (artist_id);

CREATE FUNCTION performance_video_links_record_deletion() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    EXECUTE format('INSERT INTO %I.performance_video_link_deletions (id, artist_id, platform, video_id, link_seq, deleted_at)'
                   ' VALUES ($1, $2, $3, $4, $5, now()) ON CONFLICT (id, artist_id) DO NOTHING', TG_TABLE_SCHEMA)
        USING OLD.id, OLD.artist_id, OLD.platform, OLD.video_id, OLD.seq;
    RETURN NULL;
END $$;

-- 35일보다 오래된 기록은 복원에 쓰이지 않는다(ADR 15번). 운영자 작업 없이 커밋 때 정리한다(아래 지연 제약 트리거).
-- 색인으로 만료된 기록만 찾고, 100개까지, 다른 트랜잭션이 잠근 기록은 건너뛴다(기다리면 교착).
-- 행 트리거라 한 트랜잭션이 기록을 여러 줄 쓰면 줄마다 돈다. 트랜잭션 범위 설정(set_config의 마지막 인자 true)에 표시를 남겨
-- 한 트랜잭션에서는 한 번만 지운다. 안 그러면 밀린 만료 기록이 100개를 넘을 때 줄마다 100개씩 더 지워 한 커밋이 오래 걸린다.
CREATE FUNCTION performance_video_links_cleanup_deletions() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF current_setting('nsu.pvl_deletions_cleanup_done', true) = 'on' THEN
        RETURN NULL;
    END IF;
    PERFORM set_config('nsu.pvl_deletions_cleanup_done', 'on', true);
    EXECUTE format('DELETE FROM %1$I.performance_video_link_deletions WHERE (id, artist_id) IN ('
                   'SELECT id, artist_id FROM %1$I.performance_video_link_deletions'
                   ' WHERE deleted_at < now() - interval ''35 days'''
                   ' ORDER BY deleted_at LIMIT 100 FOR UPDATE SKIP LOCKED)', TG_TABLE_SCHEMA);
    RETURN NULL;
END $$;

-- 커밋 검사(15번): 기록 시각(트랜잭션 시작)과 커밋 사이를 묶는다. 커밋 때 시작 뒤 TG_ARGV[0]이 지났으면 커밋을 거절한다.
-- 지연 제약 트리거라 트랜잭션 끝에 돈다. 트랜잭션 수명 설정은 읽지도 바꾸지도 않는다.
CREATE FUNCTION performance_video_links_check_commit_age() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF clock_timestamp() - now() > TG_ARGV[0]::interval THEN
        RAISE EXCEPTION '트랜잭션이 시작된 지 %를 넘겨 공연 영상 링크 변경을 커밋할 수 없다', TG_ARGV[0]
            USING ERRCODE = 'invalid_transaction_state';
    END IF;
    RETURN NULL;
END $$;

-- 링크 추가는 1분(신고 처리 뒤 확인을 2분 뒤에 돌리는 근거).
CREATE CONSTRAINT TRIGGER trg_performance_video_links_commit_age
    AFTER INSERT ON performance_video_links
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_check_commit_age('1 minute');

-- 두 기록 표의 모든 쓰기(행 트리거, 앱의 0행 기록, runbook 신고 처리 SQL)는 1시간. 신고 처리 기록 표에도 같은 트리거를 둔다.
CREATE CONSTRAINT TRIGGER trg_performance_video_link_deletions_commit_age
    AFTER INSERT OR UPDATE ON performance_video_link_deletions
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_check_commit_age('1 hour');

-- 만료 기록 정리(15번)는 트랜잭션의 마지막에 한다. 중간에 하면 다른 아티스트의 만료 기록을 잠근 채 다음 문장을 이어 가
-- 동시 탈퇴나 신고 처리와 탈퇴가 서로의 기록을 기다리다 교착할 수 있다.
CREATE CONSTRAINT TRIGGER trg_performance_video_link_deletions_cleanup
    AFTER INSERT OR UPDATE ON performance_video_link_deletions
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_cleanup_deletions();

-- 본인 삭제, runbook 삭제, 탈퇴 트리거의 DELETE, 운영자 SQL이 모두 이 트리거를 지난다.
CREATE TRIGGER trg_performance_video_links_record_deletion
    AFTER DELETE ON performance_video_links
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_record_deletion();

-- 신고 처리 기록(ADR 11·15번): runbook이 지울 대상을 먼저 남긴다. 표만 백업에서 되돌릴 때 이 기록에 맞고
-- 기록 이전에 추가된 행은 옮기지 않는다. artist_id가 비면 그 영상의 모든 아티스트다. 35일 정리는 runbook SQL이 한다.
CREATE TABLE performance_video_link_takedowns (
    id          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    platform    TEXT        NOT NULL CHECK (platform IN ('YOUTUBE', 'VIMEO')),
    video_id    TEXT        NOT NULL,
    artist_id   UUID        REFERENCES users (id),
    recorded_at TIMESTAMPTZ NOT NULL,
    -- 링크 표와 같은 형식. 잘못 옮긴 영상 ID는 기록되지 않고 SQL이 실패한다.
    CHECK (
        (platform = 'YOUTUBE' AND video_id ~ '^[A-Za-z0-9_-]{11}$')
        OR (platform = 'VIMEO' AND video_id ~ '^[0-9]{6,12}$')
    )
);

CREATE CONSTRAINT TRIGGER trg_performance_video_link_takedowns_commit_age
    AFTER INSERT OR UPDATE ON performance_video_link_takedowns
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_check_commit_age('1 hour');

-- 두 기록 표의 고정(15번 복원 전제): 지운 링크 기록은 지운 시각만 바꿀 수 있다(앱의 0행 기록이 시각을 바꾼다).
CREATE FUNCTION performance_video_link_deletions_keep_record() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF (NEW.id, NEW.artist_id, NEW.platform, NEW.video_id, NEW.link_seq)
       IS DISTINCT FROM (OLD.id, OLD.artist_id, OLD.platform, OLD.video_id, OLD.link_seq) THEN
        RAISE EXCEPTION '지운 링크 기록은 지운 시각만 바꿀 수 있다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_performance_video_link_deletions_keep_record
    BEFORE UPDATE ON performance_video_link_deletions
    FOR EACH ROW EXECUTE FUNCTION performance_video_link_deletions_keep_record();

-- 신고 처리 기록은 바꿀 수 없다. 고칠 것이 있으면 새 신고 처리 SQL로 다시 기록한다.
CREATE FUNCTION performance_video_link_takedowns_reject_update() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    RAISE EXCEPTION '신고 처리 기록은 바꿀 수 없다' USING ERRCODE = 'check_violation';
END $$;

CREATE TRIGGER trg_performance_video_link_takedowns_reject_update
    BEFORE UPDATE ON performance_video_link_takedowns
    FOR EACH ROW EXECUTE FUNCTION performance_video_link_takedowns_reject_update();
