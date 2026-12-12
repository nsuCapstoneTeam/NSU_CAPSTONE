-- 공연 영상 링크 (17 공연 영상 링크 API §5, ADR external_links/01).
-- 한 행이 링크 하나다. artist_id가 users.id를 참조한다. FK에 ON DELETE를 두지 않는다.
-- 원래 주소는 저장하지 않는다. 응답 url은 서버가 platform·video_id·vimeo_hash로 만든다(ADR 4번).

-- FK를 만들 때 users에 SHARE ROW EXCLUSIVE 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE performance_video_links (
    id         UUID        PRIMARY KEY,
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
    -- 추가 트랜잭션을 1분으로 묶는다. 신고 처리 SQL이 시작될 때 아직 커밋되지 않은 추가는 기록 시각 뒤 2분 안에 끝나므로 확인을 2분 뒤에 돌린다(ADR 15번).
    EXECUTE format('SELECT %I.performance_video_links_bound_transaction(interval ''1 minute'')', TG_TABLE_SCHEMA);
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

-- 가드는 INSERT에만 있으므로 주인을 바꾸는 UPDATE는 막는다.
CREATE FUNCTION performance_video_links_keep_owner() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF NEW.artist_id <> OLD.artist_id THEN
        RAISE EXCEPTION '공연 영상 링크의 주인은 바꿀 수 없다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_performance_video_links_keep_owner
    BEFORE UPDATE OF artist_id ON performance_video_links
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

-- 지운 링크 기록(ADR 15번): 표만 백업에서 되돌릴 때 (id, 소유 아티스트)가 같은 행을 옮기지 않는다. 영상·제목은 담지 않는다.
-- 앱의 0행 삭제는 요청한 아티스트로 기록하므로 다른 아티스트가 남의 링크 id를 지워도 그 아티스트의 행은 제외되지 않는다.
-- 탈퇴한 사용자의 기록은 탈퇴 함수가 지우므로 외래키는 두지 않는다.
CREATE TABLE performance_video_link_deletions (
    id         UUID        NOT NULL,
    artist_id  UUID        NOT NULL,
    deleted_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (id, artist_id)
);

CREATE FUNCTION performance_video_links_record_deletion() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    EXECUTE format('INSERT INTO %I.performance_video_link_deletions (id, artist_id, deleted_at) VALUES ($1, $2, now())'
                   ' ON CONFLICT (id, artist_id) DO NOTHING', TG_TABLE_SCHEMA)
        USING OLD.id, OLD.artist_id;
    -- 35일보다 오래된 기록은 복원에 쓰이지 않는다(ADR 15번). 운영자 작업 없이 여기서 정리한다.
    EXECUTE format('DELETE FROM %I.performance_video_link_deletions WHERE deleted_at < now() - interval ''35 days''',
                   TG_TABLE_SCHEMA);
    RETURN NULL;
END $$;

-- 기록 시각(트랜잭션 시작)과 커밋 사이를 묶는다(ADR 15번). 시작 뒤 max_age가 지난 쓰기는 거절한다.
-- 트랜잭션마다 절대 마감 시각 하나를 둔다(트랜잭션 안에서만 사는 설정 performance_video_links.deadline).
-- 처음 부를 때: 마감 = least(지금 + max_age, 시작 + 이미 걸린 transaction_timeout). 다시 부를 때: least(저장한 마감, 지금 + max_age).
-- 마감은 늦춰지지 않고, 경과 시간을 두 번 빼지도 않는다(행마다 부르는 트리거). 남은 시간이 없으면 거절한다.
-- 다시 걸 때는 언제나 0으로 끈 뒤 남은 시간을 건다(설정값만 바뀌고 도는 타이머는 줄지 않으므로, V33과 같은 방식).
CREATE FUNCTION performance_video_links_bound_transaction(max_age interval) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    t timestamptz := clock_timestamp();
    current_limit interval := current_setting('transaction_timeout')::interval;
    stored text := current_setting('performance_video_links.deadline', true);
    deadline timestamptz := t + max_age;
BEGIN
    IF t - now() > max_age THEN
        RAISE EXCEPTION '트랜잭션이 시작된 지 %를 넘겨 공연 영상 링크를 쓸 수 없다', max_age
            USING ERRCODE = 'invalid_transaction_state';
    END IF;
    IF stored IS NOT NULL AND stored <> '' THEN
        deadline := least(deadline, stored::timestamptz);
    ELSIF current_limit > interval '0' THEN
        deadline := least(deadline, now() + current_limit);
    END IF;
    IF deadline - t < interval '1 millisecond' THEN
        RAISE EXCEPTION '트랜잭션 수명이 끝나 공연 영상 링크를 쓸 수 없다'
            USING ERRCODE = 'invalid_transaction_state';
    END IF;
    PERFORM set_config('performance_video_links.deadline', deadline::text, true);
    PERFORM set_config('transaction_timeout', '0', true);
    PERFORM set_config('transaction_timeout', floor(extract(epoch FROM deadline - t) * 1000)::bigint::text, true);
END $$;

-- 두 기록 표의 모든 쓰기(행 트리거, 앱의 0행 기록, runbook 신고 처리 SQL)가 이 트리거를 지난다. BEFORE INSERT OR UPDATE, 1시간.
-- 삽입 가드는 맨 앞에서 같은 함수를 1분으로 부른다(신고 처리 뒤 확인을 2분 뒤에 돌리는 근거).
CREATE FUNCTION performance_video_links_bound_record_write() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    EXECUTE format('SELECT %I.performance_video_links_bound_transaction(interval ''1 hour'')', TG_TABLE_SCHEMA);
    RETURN NEW;
END $$;

CREATE TRIGGER trg_performance_video_link_deletions_bound_transaction
    BEFORE INSERT OR UPDATE ON performance_video_link_deletions
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_bound_record_write();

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
    recorded_at TIMESTAMPTZ NOT NULL
);

CREATE TRIGGER trg_performance_video_link_takedowns_bound_transaction
    BEFORE INSERT OR UPDATE ON performance_video_link_takedowns
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_bound_record_write();
