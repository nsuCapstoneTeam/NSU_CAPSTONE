#!/usr/bin/env bash
# 시연 서버에서 RDS에 psql로 접속한다 (NSU-151). 일회성 컨테이너로 띄우고 끝나면 지운다(--rm).
# 호스트에 PostgreSQL 클라이언트를 설치하지 않는다.
#
#   sudo /opt/nsu-demo/bin/psql.sh                       앱 계정, 읽기 전용(결과 확인 SQL)
#   sudo /opt/nsu-demo/bin/psql.sh -f /opt/nsu-demo/sql/check.sql
#   sudo /opt/nsu-demo/bin/psql.sh --write ...           앱 계정, 쓰기 허용(필요할 때만)
#   <관리자 비밀번호> | sudo /opt/nsu-demo/bin/psql.sh --admin -f <SQL 파일>
#
# - 앱 계정: 접속 값과 비밀번호를 /run 환경 파일(write-env.sh)에서 읽는다. 기본은 읽기 전용 거래
#   (default_transaction_read_only=on)라 확인용 SQL이 실수로 데이터를 바꾸지 못한다.
# - --admin: RDS 관리자(nsu_admin). 비밀번호는 서버에 두지 않는다(/nsu-demo-admin/은 인스턴스 역할이 못 읽는다).
#   운영자 PC에서 표준 입력 첫 줄로 넘긴다. 대화형으로 쓰지 않고 -f로 SQL 파일만 돌린다.
#     aws ssm get-parameter --name /nsu-demo-admin/DB_MASTER_PASSWORD --with-decryption \
#       --query Parameter.Value --output text --profile nsu-demo \
#       | ssh <계정>@<서버> sudo /opt/nsu-demo/bin/psql.sh --admin -f /opt/nsu-demo/sql/db-bootstrap.sql
# - 비밀번호는 환경 변수 이름(-e PGPASSWORD)으로만 컨테이너에 넘기고 명령 인수에 넣지 않는다.
# - TLS: RDS 인증서 묶음이 있으면 verify-full, 없으면 require.
#
# 환경 변수
#   NSU_ENV_FILE     환경 파일 (기본 /run/nsu-demo/backend.env)
#   NSU_PSQL_IMAGE   기본 pgvector/pgvector:0.8.6-pg18 (로컬 개발과 같은 이미지, psql 18)
#   NSU_RDS_CA       RDS 인증서 묶음 (기본 /opt/nsu-demo/rds-ca/global-bundle.pem)
#   NSU_DOCKER_NET   컨테이너 네트워크 (기본 Docker 기본값. 로컬 시험에서만 바꾼다)
set -euo pipefail

ENV_FILE="${NSU_ENV_FILE:-/run/nsu-demo/backend.env}"
IMAGE="${NSU_PSQL_IMAGE:-pgvector/pgvector:0.8.6-pg18}"
RDS_CA="${NSU_RDS_CA:-/opt/nsu-demo/rds-ca/global-bundle.pem}"

die() { echo "psql.sh: $*" >&2; exit 1; }
env_value() {
  local line
  line="$(grep -m1 -E "^$1=" "$ENV_FILE" 2>/dev/null || true)"
  printf '%s' "${line#*=}"
}

mode=app
case "${1:-}" in
  --admin) mode=admin; shift ;;
  --write) mode=write; shift ;;
esac

[[ -r "$ENV_FILE" ]] || die "환경 파일을 읽을 수 없습니다: $ENV_FILE (sudo로, write-env.sh 뒤에)"
host="$(env_value POSTGRES_HOST)"
port="$(env_value POSTGRES_PORT)"
db="$(env_value POSTGRES_DB)"
[[ -n "$host" && -n "$db" ]] || die "POSTGRES_HOST·POSTGRES_DB가 환경 파일에 없습니다"

if [[ "$mode" == admin ]]; then
  [[ ! -t 0 ]] || die "--admin은 관리자 비밀번호를 표준 입력으로 받습니다(사용법은 파일 머리말)"
  IFS= read -r PGPASSWORD || true
  [[ -n "$PGPASSWORD" ]] || die "표준 입력에 비밀번호가 없습니다"
  [[ " $* " == *" -f "* ]] || die "--admin은 -f <SQL 파일>로만 씁니다"
  user=nsu_admin
  # 앱 계정 비밀번호는 SQL이 \getenv로 읽는다(db-bootstrap.sql)
  NSU_APP_PASSWORD="$(env_value SPRING_DATASOURCE_PASSWORD)"
  NSU_APP_USER="$(env_value POSTGRES_USER)"
  export NSU_APP_PASSWORD NSU_APP_USER
  pass_env=(-e NSU_APP_PASSWORD -e NSU_APP_USER)
else
  user="$(env_value POSTGRES_USER)"
  PGPASSWORD="$(env_value SPRING_DATASOURCE_PASSWORD)"
  [[ -n "$user" && -n "$PGPASSWORD" ]] || die "POSTGRES_USER·SPRING_DATASOURCE_PASSWORD가 환경 파일에 없습니다"
  pass_env=()
fi
export PGPASSWORD

if [[ "$mode" == app ]]; then export PGOPTIONS="-c default_transaction_read_only=on"; else export PGOPTIONS=""; fi

tls=(-e PGSSLMODE=require)
mounts=()
# -f로 준 파일은 같은 경로로 읽기 전용 연결한다
args=("$@")
for ((i = 0; i < ${#args[@]}; i++)); do
  if [[ "${args[$i]}" == -f ]]; then
    f="${args[$((i + 1))]:-}"
    [[ -r "$f" ]] || die "SQL 파일을 읽을 수 없습니다: $f"
    # 컨테이너 마운트 대상은 절대 경로여야 한다. psql에도 같은 절대 경로를 넘긴다
    f="$(cd "$(dirname "$f")" && pwd)/$(basename "$f")"
    args[$((i + 1))]="$f"
    mounts+=(-v "$f:$f:ro")
  fi
done
if [[ -r "$RDS_CA" ]]; then
  tls=(-e PGSSLMODE=verify-full -e PGSSLROOTCERT=/rds-ca.pem)
  mounts+=(-v "$RDS_CA:/rds-ca.pem:ro")
fi
set -- ${args[@]+"${args[@]}"} # -f 경로를 절대 경로로 바꾼 인수를 psql에 넘긴다
net=()
[[ -z "${NSU_DOCKER_NET:-}" ]] || net=(--network "$NSU_DOCKER_NET")
tty=(-i)
[[ -t 0 && -t 1 ]] && tty=(-it)

# 빈 배열은 ${a[@]+"${a[@]}"}로 펼친다(macOS bash 3.2의 set -u 대응)
exec docker run --rm "${tty[@]}" ${net[@]+"${net[@]}"} ${mounts[@]+"${mounts[@]}"} "${tls[@]}" \
  -e PGPASSWORD -e PGOPTIONS ${pass_env[@]+"${pass_env[@]}"} \
  -e PGHOST="$host" -e PGPORT="${port:-5432}" -e PGDATABASE="$db" -e PGUSER="$user" \
  "$IMAGE" psql -v ON_ERROR_STOP=1 "$@"
