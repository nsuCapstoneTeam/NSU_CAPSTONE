#!/usr/bin/env bash
# 시연 서버 접속 단계 바꾸기: team(팀 전용) / public(공개) / closed(닫음, /privacy만).
# ADR docs/adr/demo_environment/02_aws_demo_infrastructure.md "팀 전용 접속(N5)".
#
#   set-access-stage.sh team|public|closed
#   set-access-stage.sh status
#
# 단계 파일을 current.conf로 복사하고(새 파일로 쓴 뒤 이름 바꾸기) nginx -t가 통과하면 다시 읽힌다.
# nginx -t나 reload가 실패하면 이전 내용으로 되돌린다.
# 단계를 바꾸는 호출은 한 번에 하나만 돈다(잠금 폴더). 죽은 프로세스의 잠금을 치우는 순간에 두 호출이
# 겹치는 경쟁은 막지 않는다. 운영자 한 명이 손으로 돌리는 스크립트라 한계로 둔다.
# pid를 쓰기 전에 죽어 빈 잠금이 남으면 $ACCESS_DIR/.stage.lock을 직접 지운다.
# 링크를 쓰지 않는 것은 Docker Desktop 바인드 마운트가 링크 변경을
# 컨테이너에 늦게 반영해 로컬 시험과 서버 동작이 달라지기 때문이다.
# backend는 다시 시작하지 않는다.
#
# 환경 변수
#   NSU_ACCESS_DIR  단계 파일 폴더 (기본 /opt/nsu-demo/nginx/access)
#   NSU_LOCK_TRIES  잠금을 기다리는 횟수(0.2초 간격, 기본 150)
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

# 호출이 겹치면 한쪽이 설치한 단계를 다른 쪽이 검사·reload해 잘못된 단계를 성공으로 보고할 수 있다.
# 이전 단계 조회부터 reload·복원까지 잠금 폴더 하나로 묶는다(flock은 로컬 시험 환경 macOS에 없다).
LOCK="$ACCESS_DIR/.stage.lock"
tries="${NSU_LOCK_TRIES:-150}"
until mkdir "$LOCK" 2>/dev/null; do
  holder="$(cat "$LOCK/pid" 2>/dev/null || true)"
  # 잠금을 쥔 프로세스가 죽었으면(kill -9 등) 남은 잠금을 치운다
  if [[ -n "$holder" ]] && ! kill -0 "$holder" 2>/dev/null; then rm -rf "$LOCK"; continue; fi
  tries=$((tries - 1))
  (( tries > 0 )) || die "다른 단계 변경이 끝나지 않아 기다리다 그만뒀습니다($LOCK)"
  sleep 0.2
done
echo "$$" > "$LOCK/pid"
backup="$(mktemp)"
trap 'rm -f "$backup"; rm -rf "$LOCK"' EXIT
previous="$(current_stage)"
if [[ -f "$ACCESS_DIR/current.conf" ]]; then cp "$ACCESS_DIR/current.conf" "$backup"; fi

install_file "$ACCESS_DIR/$stage.conf"
if ! "${NGINX_EXEC[@]}" nginx -t; then
  if [[ -s "$backup" ]]; then install_file "$backup"; fi
  die "nginx -t 실패. 이전 단계(${previous:-없음})로 되돌렸습니다"
fi
if ! "${NGINX_EXEC[@]}" nginx -s reload; then
  # 실행 중인 nginx는 이전 설정 그대로인데 current.conf만 새 단계로 남으면 status가 거짓을 말한다
  if [[ -s "$backup" ]]; then
    install_file "$backup"
    if "${NGINX_EXEC[@]}" nginx -s reload; then
      die "reload 실패. 이전 단계(${previous:-없음})로 되돌렸습니다"
    fi
    die "reload 실패, 이전 단계로 되돌린 뒤의 reload도 실패했습니다. 실행 중인 nginx의 접속 단계를 알 수 없으니 직접 확인하세요"
  fi
  die "reload 실패(되돌릴 이전 설정이 없습니다). 실행 중인 nginx의 접속 단계를 직접 확인하세요"
fi
echo "단계를 바꿨습니다: ${previous:-없음} → $stage"
