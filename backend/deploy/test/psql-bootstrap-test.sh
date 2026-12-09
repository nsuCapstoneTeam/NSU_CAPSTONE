#!/usr/bin/env bash
# psql.sh와 db-bootstrap.sql의 로컬 시험(NSU-151). AWS 없이 Docker로 확인한다.
# RDS처럼 슈퍼유저가 아닌 관리자(nsu_admin: CREATEROLE·CREATEDB)가 DB를 가진 상태에서 시작한다.
#
#   backend/deploy/test/psql-bootstrap-test.sh
#
# 환경 변수
#   PG_IMAGE   기본 pgvector/pgvector:0.8.6-pg18 (로컬 개발과 같은 이미지)
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
PG_IMAGE="${PG_IMAGE:-pgvector/pgvector:0.8.6-pg18}"
NET="nsu-psql-test-$$"
PG="nsu-pg-test-$$"
TMP="$(mktemp -d)"
cleanup() {
  docker rm -f "$PG" >/dev/null 2>&1 || true
  docker network rm "$NET" >/dev/null 2>&1 || true
  rm -rf "$TMP"
}
trap cleanup EXIT

fails=0
check() {
  if [[ "$2" == "$3" ]]; then echo "  통과  $1"; else echo "  실패  $1 (기대 [$2], 실제 [$3])"; fails=$((fails + 1)); fi
}

SUPER_PW="$(openssl rand -hex 16)"
ADMIN_PW="$(openssl rand -hex 32)"
APP_PW="$(openssl rand -hex 32)"

docker network create "$NET" >/dev/null
docker run -d --name "$PG" --network "$NET" -e POSTGRES_PASSWORD="$SUPER_PW" "$PG_IMAGE" >/dev/null
for _ in $(seq 1 60); do docker exec "$PG" pg_isready -U postgres >/dev/null 2>&1 && break; sleep 0.5; done
sleep 1
# RDS 상태 흉내: 관리자는 슈퍼유저가 아니고 DB를 가진다
printf "CREATE ROLE nsu_admin LOGIN CREATEROLE CREATEDB PASSWORD '%s';\nCREATE DATABASE capstone_db OWNER nsu_admin;\n" "$ADMIN_PW" \
  | docker exec -i "$PG" psql -q -U postgres -v ON_ERROR_STOP=1 >/dev/null
# pgvector는 trusted 확장이 아니라 로컬에서는 슈퍼유저만 만든다. RDS에서는 rds_superuser(nsu_admin)가 만든다(미검증).
# 그래서 시험은 확장을 미리 만들어 두고, bootstrap이 이미 있는 확장을 그대로 넘기는지만 본다.
docker exec "$PG" psql -q -U postgres -d capstone_db -v ON_ERROR_STOP=1 \
  -c 'CREATE EXTENSION vector; CREATE EXTENSION btree_gist' >/dev/null

write_env() { # 앱 비밀번호
  (umask 077; cat > "$TMP/backend.env" <<EOF
POSTGRES_HOST=$PG
POSTGRES_PORT=5432
POSTGRES_DB=capstone_db
POSTGRES_USER=capstone
SPRING_DATASOURCE_PASSWORD=$1
EOF
  )
}
write_env "$APP_PW"

# 시험용 Postgres는 TLS가 없어 require 대신 끈 사본을 쓴다(서버에서는 require·verify-full)
sed 's/PGSSLMODE=require/PGSSLMODE=disable/' "$HERE/ec2/psql.sh" > "$TMP/psql-notls.sh"
chmod +x "$TMP/psql-notls.sh"
P() { NSU_ENV_FILE="$TMP/backend.env" NSU_DOCKER_NET="$NET" NSU_PSQL_IMAGE="$PG_IMAGE" NSU_RDS_CA=/없음 \
  "$TMP/psql-notls.sh" "$@"; }
cp "$HERE/ec2/db-bootstrap.sql" "$TMP/db-bootstrap.sql"
chmod a+r "$TMP/db-bootstrap.sql"

echo "== 관리자 첫 준비"
code=0
out="$(printf '%s\n' "$ADMIN_PW" | P --admin -f "$TMP/db-bootstrap.sql" 2>&1)" || code=$?
check "종료 0" 0 "$code"
check "확장 vector 0.8.6" 1 "$(printf '%s' "$out" | grep -c '0\.8\.6')"
check "출력에 앱 비밀번호 없음" 0 "$(printf '%s' "$out" | grep -cF "$APP_PW" || true)"
check "DB 소유자" capstone "$(P -tAc "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname='capstone_db'")"
check "앱 계정이 슈퍼유저 아님" f "$(P -tAc "SELECT rolsuper FROM pg_roles WHERE rolname='capstone'")"

echo "== 다시 돌려도 됨"
check "두 번째 실행 종료 0" 0 "$(printf '%s\n' "$ADMIN_PW" | P --admin -f "$TMP/db-bootstrap.sql" >/dev/null 2>&1; echo $?)"

echo "== 앱 계정: 기본은 읽기 전용"
check "읽기 성공" 1 "$(P -tAc 'SELECT 1')"
check "쓰기 거절" 1 "$(P -c 'CREATE TABLE t_ro(x int)' 2>&1 | grep -c 'read-only transaction')"
echo "== 앱 계정 --write (Flyway가 하는 일)"
check "표 만들기" 0 "$(P --write -c 'CREATE TABLE t_rw(x int)' >/dev/null 2>&1; echo $?)"
check "확장 IF NOT EXISTS는 그대로 통과" 0 "$(P --write -c 'CREATE EXTENSION IF NOT EXISTS vector; CREATE EXTENSION IF NOT EXISTS btree_gist' >/dev/null 2>&1; echo $?)"

echo "== 비밀번호 바꾸면 따라감"
NEW_PW="$(openssl rand -hex 32)"
write_env "$NEW_PW"
printf '%s\n' "$ADMIN_PW" | P --admin -f "$TMP/db-bootstrap.sql" >/dev/null 2>&1
check "새 비밀번호로 접속" 1 "$(P -tAc 'SELECT 1')"

echo "== 거절"
check "관리자 비밀번호 틀림" 1 "$(printf 'wrong\n' | P --admin -f "$TMP/db-bootstrap.sql" 2>&1 | grep -c 'password authentication failed')"
check "--admin은 -f 없이 안 됨" 1 "$(printf '%s\n' "$ADMIN_PW" | P --admin -c 'SELECT 1' 2>&1 | grep -c -- '-f <SQL 파일>')"
write_env "$NEW_PW"
sed -i.bak 's/^POSTGRES_USER=.*/POSTGRES_USER=rdsadmin/' "$TMP/backend.env"
check "예약 역할 이름(rdsadmin)은 거절" 1 "$(printf '%s\n' "$ADMIN_PW" | P --admin -f "$TMP/db-bootstrap.sql" 2>&1 | grep -c 'nsu_admin·postgres·rds')"
write_env "$NEW_PW"
write_env "$NEW_PW"
check "상대 경로 SQL 파일도 읽음" 1 "$(cd "$TMP" && printf '%s\n' "$ADMIN_PW" | P --admin -f db-bootstrap.sql 2>&1 | grep -c 'max_connections')"
write_env "short"
check "앱 비밀번호가 짧으면 멈춤" 1 "$(printf '%s\n' "$ADMIN_PW" | P --admin -f "$TMP/db-bootstrap.sql" 2>&1 | grep -c '32자보다 짧습니다')"

echo
if (( fails > 0 )); then echo "실패 ${fails}건"; exit 1; fi
echo "모두 통과"
