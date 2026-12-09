-- 시연 RDS 첫 준비 (NSU-151). RDS 관리자(nsu_admin)로 한 번 돌린다. 다시 돌려도 된다.
--   <관리자 비밀번호> | sudo /opt/nsu-demo/bin/psql.sh --admin -f /opt/nsu-demo/sql/db-bootstrap.sql
-- 절차: docs/runbook/demo_aws_setup.md "⑦ DB 첫 준비"
--
-- 하는 일
--   1. 앱 계정(POSTGRES_USER)을 만들고 비밀번호를 /run 환경 파일의 SPRING_DATASOURCE_PASSWORD로 맞춘다.
--      비밀번호는 \getenv로 읽어 SQL 문에 넣는다. log_statement=none(L1)이라 DB 로그에 남지 않는다.
--   2. Flyway V1·V13의 확장(vector, btree_gist)을 관리자 권한으로 미리 만든다. 앱 계정의
--      CREATE EXTENSION IF NOT EXISTS는 이미 있어 아무것도 하지 않는다.
--   3. 앱 계정을 DB 소유자로 한다. Flyway가 public 스키마에 표를 만든다(PostgreSQL 15부터 public은 DB 소유자 것).
--   4. D5·L1과 PR #344(max_connections)의 확인 값을 출력한다. 결과는 runbook 확인 칸에 옮긴다.

\getenv app_user NSU_APP_USER
\getenv app_password NSU_APP_PASSWORD

-- rdsadmin·pg_* 같은 서버 예약 역할이면 기존 역할의 비밀번호를 바꾸려 들 수 있어 거부한다
SELECT (:'app_user' ~ '^[a-z_][a-z0-9_]*$' AND :'app_user' <> 'nsu_admin'
        AND :'app_user' !~ '^(pg_|rds)' AND :'app_user' <> 'postgres') AS app_user_ok \gset
\if :app_user_ok
\else
  DO $$ BEGIN RAISE EXCEPTION 'POSTGRES_USER가 없거나 올바르지 않습니다(영문 소문자·숫자·_, nsu_admin·postgres·rds*·pg_* 불가)'; END $$;
\endif
SELECT (length(:'app_password') >= 32) AS app_password_ok \gset
\if :app_password_ok
\else
  DO $$ BEGIN RAISE EXCEPTION 'SPRING_DATASOURCE_PASSWORD가 없거나 32자보다 짧습니다. put-secret.sh로 넣고 write-env.sh를 다시 돌리세요'; END $$;
\endif

SELECT NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'app_user') AS create_role \gset
\if :create_role
  CREATE ROLE :"app_user" LOGIN;
\endif
-- 비밀번호는 매번 맞춘다(Parameter Store 값을 바꾼 뒤 다시 돌리면 따라간다)
-- SUPERUSER 등 속성은 적지 않는다. 새 역할의 기본값이 "없음"이고, 슈퍼유저가 아닌 RDS 관리자는
-- NOSUPERUSER를 적기만 해도 거절된다(로컬 시험으로 확인)
ALTER ROLE :"app_user" WITH LOGIN PASSWORD :'app_password';
\unset app_password

-- 확장은 소유자를 넘기기 전에 만든다(관리자가 DB의 CREATE 권한을 가진 동안)
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS btree_gist;

-- 관리자가 앱 계정으로 SET ROLE 할 수 있어야 DB 소유자를 넘길 수 있고, 초기화 때 앱 계정의 객체를 지울 수 있다
GRANT :"app_user" TO nsu_admin WITH SET TRUE;
SELECT current_database() AS db \gset
ALTER DATABASE :"db" OWNER TO :"app_user";

\echo '== 확인 값 (D5·L1·PR #344)'
SELECT current_setting('server_version')              AS server_version,       -- D5: 18로 시작
       (SELECT extversion FROM pg_extension WHERE extname = 'vector') AS pgvector, -- D5: 0.8.6
       current_setting('log_error_verbosity')         AS log_error_verbosity,  -- L1: terse
       current_setting('log_statement')               AS log_statement,        -- L1: none
       current_setting('log_min_duration_statement')  AS log_min_duration,     -- L1: -1
       current_setting('max_connections')             AS max_connections;      -- PR #344 기록
-- D5: 앱 계정으로 본 transaction_timeout이 0이거나 2분 이하. 역할·DB에 따로 둔 값이 없는지 본다
SELECT coalesce(r.rolname, '(모든 역할)') AS role, coalesce(d.datname, '(모든 DB)') AS db, s.setconfig
  FROM pg_db_role_setting s
  LEFT JOIN pg_roles r ON r.oid = s.setrole
  LEFT JOIN pg_database d ON d.oid = s.setdatabase;
\echo 'transaction_timeout(기본):'
SHOW transaction_timeout;
