-- 시연 RDS에 AI 서버 전용 DB 사용자(nsu_ai)를 만든다 (NSU-230). db-bootstrap.sql을 돌린 뒤에 쓴다. 다시 돌려도 된다.
-- RDS 관리자로 Spring EC2에서 psql.sh --admin으로 돌린다. 접속 값은 임시 환경 파일(NSU_ENV_FILE)로 주고,
-- 거기에 POSTGRES_USER=nsu_ai, SPRING_DATASOURCE_PASSWORD=<AI DB 비밀번호>를 넣는다.
-- 절차: docs/runbook/demo_ai_server.md
--
-- 하는 일
--   1. nsu_ai를 만들고 비밀번호를 맞춘다.
--   2. DB에 접속하고 스키마를 만들 권한만 준다. AI migration이 ai_embeddings 스키마를 만들어 그 주인이 된다.
--      Spring의 public 스키마 표는 읽지도 만들지도 못한다.

\getenv env_user NSU_APP_USER
\getenv ai_password NSU_APP_PASSWORD

-- Spring의 환경 파일로 잘못 돌리면 AI 계정 비밀번호가 앱 계정 비밀번호로 바뀌므로 멈춘다
SELECT (:'env_user' = 'nsu_ai') AS env_ok \gset
\if :env_ok
\else
  DO $$ BEGIN RAISE EXCEPTION '환경 파일의 POSTGRES_USER가 nsu_ai가 아닙니다. NSU_ENV_FILE로 AI용 임시 환경 파일을 주세요'; END $$;
\endif
SELECT (length(:'ai_password') >= 32) AS ai_password_ok \gset
\if :ai_password_ok
\else
  DO $$ BEGIN RAISE EXCEPTION 'AI DB 비밀번호가 없거나 32자보다 짧습니다'; END $$;
\endif

SELECT NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'nsu_ai') AS create_role \gset
\if :create_role
  CREATE ROLE nsu_ai LOGIN;
\endif
ALTER ROLE nsu_ai WITH LOGIN PASSWORD :'ai_password';
\unset ai_password

-- 정리할 때 관리자가 nsu_ai의 객체를 지울 수 있게 한다
GRANT nsu_ai TO nsu_admin WITH SET TRUE;

-- DB 권한은 DB 소유자(앱 계정)만 줄 수 있다
SELECT current_database() AS db, pg_get_userbyid(datdba) AS db_owner
  FROM pg_database WHERE datname = current_database() \gset
SET ROLE :"db_owner";
GRANT CONNECT, CREATE ON DATABASE :"db" TO nsu_ai;
RESET ROLE;

\echo '== 확인 값'
SELECT rolsuper AS superuser,                                            -- f
       has_database_privilege('nsu_ai', current_database(), 'CREATE') AS db_create,  -- t
       has_schema_privilege('nsu_ai', 'public', 'CREATE') AS public_create           -- f
  FROM pg_roles WHERE rolname = 'nsu_ai';
