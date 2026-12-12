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
