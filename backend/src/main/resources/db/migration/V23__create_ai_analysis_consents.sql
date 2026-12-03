-- AI 추천 켜기와 AI 분석 동의 (API 13, ADR ai_recommendation_optin/00, NSU-201)
-- users를 참조하는 FK는 users에 SHARE ROW EXCLUSIVE 잠금을 잡는다.
-- 가입을 오래 막지 않도록 잠금 대기를 3초로 둔다(V7·V15·V19와 같은 이유).
SET LOCAL lock_timeout = '3s';

-- 한 행이 AI 분석 동의 한 건이자 켜 둔 기간 하나다. 열린 행(ended_at IS NULL)이 있으면 켜짐이다.
CREATE TABLE ai_analysis_consents (
    id              UUID                     PRIMARY KEY,
    -- 아티스트별 기간의 순서. 끈 시각은 seq가 가장 큰 행의 ended_at이다. 서버 시계가 어긋나도 바뀌지 않는다
    seq             BIGINT                   GENERATED ALWAYS AS IDENTITY UNIQUE,
    artist_id       UUID                     NOT NULL REFERENCES users (id),
    -- 화면에 보여 준 문구 버전, 요청 값 그대로
    consent_version VARCHAR(64)              NOT NULL,
    consented_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    ended_at        TIMESTAMP WITH TIME ZONE,
    end_reason      VARCHAR(16),
    CONSTRAINT ck_ai_analysis_consents_version CHECK (char_length(btrim(consent_version)) >= 1),
    CONSTRAINT ck_ai_analysis_consents_end_pair CHECK ((ended_at IS NULL) = (end_reason IS NULL)),
    CONSTRAINT ck_ai_analysis_consents_end_reason CHECK (end_reason IN ('WITHDRAWN', 'SUPERSEDED')),
    CONSTRAINT ck_ai_analysis_consents_end_order CHECK (ended_at >= consented_at)
);

CREATE UNIQUE INDEX uk_ai_analysis_consents_open ON ai_analysis_consents (artist_id) WHERE ended_at IS NULL;
CREATE INDEX idx_ai_analysis_consents_artist_seq ON ai_analysis_consents (artist_id, seq DESC);

-- 활성 아티스트에게만 새 동의가 생긴다. API 밖의 쓰기(운영자 SQL)도 막는다.
-- 조건과 잠금(FOR SHARE), 고정 search_path는 V11 require_active_artist_for_profile과 같다.
CREATE FUNCTION require_active_artist_for_ai_consent() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    active_artist BOOLEAN;
BEGIN
    EXECUTE format('SELECT true FROM %I.users WHERE id = $1 AND role = ''ARTIST'' AND status = ''ACTIVE'' FOR SHARE',
                   TG_TABLE_SCHEMA)
        INTO active_artist USING NEW.artist_id;
    IF active_artist IS NULL THEN
        RAISE EXCEPTION '활성 아티스트가 아닌 사용자의 AI 분석 동의는 저장할 수 없다: %', NEW.artist_id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_ai_analysis_consents_require_active_artist
    BEFORE INSERT ON ai_analysis_consents
    FOR EACH ROW
    EXECUTE FUNCTION require_active_artist_for_ai_consent();

-- 동의 버전과 시각은 한 번 쓰면 바꾸지 못한다. 허용하는 UPDATE는 열린 기간을 한 번 닫는 것뿐이다.
-- users를 읽거나 잠그지 않는다. UPDATE는 이 표의 행을 먼저 잠그므로 여기서 users를 잠그면 잠금 순서가 뒤집힌다.
CREATE FUNCTION allow_only_closing_ai_consent() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF OLD.ended_at IS NOT NULL
        OR NEW.ended_at IS NULL
        OR ROW(NEW.id, NEW.seq, NEW.artist_id, NEW.consent_version, NEW.consented_at)
            IS DISTINCT FROM ROW(OLD.id, OLD.seq, OLD.artist_id, OLD.consent_version, OLD.consented_at)
    THEN
        RAISE EXCEPTION 'AI 분석 동의는 열린 기간을 한 번 닫는 것만 바꿀 수 있다: %', OLD.id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_ai_analysis_consents_only_closing
    BEFORE UPDATE ON ai_analysis_consents
    FOR EACH ROW
    EXECUTE FUNCTION allow_only_closing_ai_consent();

-- 아티스트 설정의 성공한 쓰기 횟수. 행이 없으면 0이고 줄지 않는다.
CREATE TABLE ai_recommendation_revisions (
    artist_id UUID   PRIMARY KEY REFERENCES users (id),
    revision  BIGINT NOT NULL CONSTRAINT ck_ai_recommendation_revisions_revision CHECK (revision >= 1)
);

-- 상태와 이유. AI 추천 설정 모듈 안에서만 읽는다.
CREATE VIEW ai_recommendation_status AS
SELECT u.id                AS artist_id,
       u.status = 'ACTIVE' AS is_account_active,
       c.id IS NOT NULL    AS is_turned_on,
       EXISTS (SELECT 1 FROM music m
               WHERE m.artist_id = u.id
                 AND m.deleted_at IS NULL
                 AND m.suspended_at IS NULL
                 AND m.rights_basis IN ('DECLARED', 'VERIFIED')) AS has_recommendable_music
FROM users u
LEFT JOIN ai_analysis_consents c ON c.artist_id = u.id AND c.ended_at IS NULL
WHERE u.role = 'ARTIST';

-- AI_RECOMMENDATION_ENABLED의 유일한 정의(SSOT AI-031). 다른 모듈은 이 뷰만 읽는다. 칸을 바꾸려면 새 이름의 뷰를 만든다.
CREATE VIEW ai_recommendation_enabled_artists AS
SELECT artist_id FROM ai_recommendation_status
WHERE is_account_active AND is_turned_on AND has_recommendable_music;
