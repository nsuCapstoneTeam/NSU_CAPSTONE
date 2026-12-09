#!/usr/bin/env bash
# 시연 서버 접속 단계 바꾸기: team(팀 전용) / public(공개) / closed(닫음, /privacy만).
# ADR docs/adr/demo_environment/02_aws_demo_infrastructure.md "팀 전용 접속(N5)".
#
#   set-access-stage.sh team|public|closed
#   set-access-stage.sh status
#
# 단계 파일을 current.conf로 복사하고(새 파일로 쓴 뒤 이름 바꾸기) nginx -t가 통과하면 다시 읽힌다.
# 실패하면 이전 내용으로 되돌린다. 링크를 쓰지 않는 것은 Docker Desktop 바인드 마운트가 링크 변경을
# 컨테이너에 늦게 반영해 로컬 시험과 서버 동작이 달라지기 때문이다.
# backend는 다시 시작하지 않는다.
#
# 환경 변수
#   NSU_ACCESS_DIR  단계 파일 폴더 (기본 /opt/nsu-demo/nginx/access)
#   NSU_NGINX_EXEC  nginx 컨테이너에서 명령을 실행하는 앞부분
#                   (기본 "docker compose -f /opt/nsu-demo/compose.yaml exec -T nginx")
set -euo pipefail

ACCESS_DIR="${NSU_ACCESS_DIR:-/opt/nsu-demo/nginx/access}"
read -r -a NGINX_EXEC <<< "${NSU_NGINX_EXEC:-docker compose -f /opt/nsu-demo/compose.yaml exec -T nginx}"

die() { echo "set-access-stage: $*" >&2; exit 1; }

# 단계 파일 첫 줄 "# 단계: <이름>"으로 지금 단계를 읽는다
current_stage() {
  sed -n '1s/^# 단계: //p' "$ACCESS_DIR/current.conf" 2>/dev/null || true
}

install_file() {
  # 명령이 겹쳐도 임시 파일을 공유하지 않는다
  local tmp="$ACCESS_DIR/current.conf.new.$$"
  cp "$1" "$tmp"
  mv -f "$tmp" "$ACCESS_DIR/current.conf"
}

stage="${1:-}"
case "$stage" in
  status) echo "지금 단계: $(current_stage)"; exit 0 ;;
  team|public|closed) ;;
  *) sed -n '2,15p' "$0"; exit 2 ;;
esac

[[ -f "$ACCESS_DIR/$stage.conf" ]] || die "단계 파일이 없습니다: $ACCESS_DIR/$stage.conf"
previous="$(current_stage)"
backup="$(mktemp)"
trap 'rm -f "$backup"' EXIT
if [[ -f "$ACCESS_DIR/current.conf" ]]; then cp "$ACCESS_DIR/current.conf" "$backup"; fi

install_file "$ACCESS_DIR/$stage.conf"
if ! "${NGINX_EXEC[@]}" nginx -t; then
  if [[ -s "$backup" ]]; then install_file "$backup"; fi
  die "nginx -t 실패. 이전 단계(${previous:-없음})로 되돌렸습니다"
fi
"${NGINX_EXEC[@]}" nginx -s reload
echo "단계를 바꿨습니다: ${previous:-없음} → $stage"
