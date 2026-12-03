-- 운영자 신원, 키, 관리자 API 접속기록(ADR admin_system/00). 앱은 앞의 두 표를 읽기만 하고 접속기록은 추가만 한다.
-- 새 표 세 개만 만든다. 기존 표를 가리키는 FK가 없어 기존 표 잠금이 없다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE admin_operators (
    login VARCHAR(39) PRIMARY KEY,                       -- GitHub 아이디. 증빙 감사 operator와 같은 형식
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    disabled_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT ck_admin_operators_login CHECK (login ~ '^[A-Za-z0-9-]{1,39}$')
);
-- GitHub 아이디는 대소문자를 구분하지 않는다. Octocat과 octocat을 두 운영자로 만들지 않는다.
CREATE UNIQUE INDEX uk_admin_operators_login_ci ON admin_operators (lower(login));

CREATE TABLE admin_api_keys (
    id UUID PRIMARY KEY,
    operator_login VARCHAR(39) NOT NULL REFERENCES admin_operators (login),
    key_digest BYTEA NOT NULL,                           -- SHA-256(키). 키 원문은 저장하지 않는다
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_admin_api_keys_digest UNIQUE (key_digest),      -- 요청마다 쓰는 조회 인덱스이기도 하다
    CONSTRAINT ck_admin_api_keys_digest_length CHECK (octet_length(key_digest) = 32),
    -- 90일. 일 단위로 더하면 세션 시간대의 일광절약시간에 따라 길이가 한 시간 달라진다
    CONSTRAINT ck_admin_api_keys_lifetime CHECK (
        expires_at > created_at AND expires_at <= created_at + INTERVAL '2160 hours')
);
CREATE INDEX ix_admin_api_keys_operator ON admin_api_keys (operator_login);

CREATE TABLE admin_access_records (
    id UUID PRIMARY KEY,
    operator_login VARCHAR(39) NOT NULL REFERENCES admin_operators (login),
    api_key_id UUID NOT NULL REFERENCES admin_api_keys (id),
    request_id UUID NOT NULL,
    route VARCHAR(200) NOT NULL,                         -- 예: GET /api/admin/v1/artists/{artistId}
    subject_user_id UUID,                                -- 대상 아티스트. 계정 파기 뒤에도 기록을 남기려고 FK를 두지 않는다
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_admin_access_records_route CHECK (route ~ '^(GET|HEAD|POST|PUT|PATCH|DELETE) /api/admin/')
);
CREATE INDEX ix_admin_access_records_subject ON admin_access_records (subject_user_id, occurred_at);
CREATE INDEX ix_admin_access_records_operator ON admin_access_records (operator_login, occurred_at);
CREATE INDEX ix_admin_access_records_api_key ON admin_access_records (api_key_id);
