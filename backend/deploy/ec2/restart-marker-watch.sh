#!/usr/bin/env bash
# Redis 재가동 표지 키 감시 (NSU-151). 1분마다 cron이 실행한다(nsu-demo-marker-watch.cron).
# ADR docs/adr/demo_environment/02_aws_demo_infrastructure.md "재가동 표지 키 감시".
#
# - 감시가 꺼져 있으면(켜기 파일 없음) 아무것도 하지 않는다. 표지 키를 넣기 전(첫 배포)에는 켜지 않고,
#   배포 요구사항 §3.4 "Redis 재가동 절차" 2번 뒤에 켠다.
# - Redis에 연결하지 못하면 아무것도 하지 않는다. 그동안 backend의 발송은 Redis 장애로 이미 503이다.
# - EXISTS ops:restart-marker가 0이면 backend를 멈추고 #dev webhook으로 한 번 알린다.
#   알린 뒤에는 표지 키가 다시 생길 때까지 같은 알림을 되풀이하지 않는다(backend 정지는 매번 한다).
#
# 비밀값(Redis AUTH 토큰, webhook 주소)은 /run의 환경 파일에서 읽고 명령 인수·로그에 남기지 않는다.
# Redis 비밀번호는 REDISCLI_AUTH 환경 변수로 redis-cli에 넘긴다.
#
# 환경 변수(기본값은 시연 서버 기준)
#   NSU_ENV_FILE        backend 환경 파일 (기본 /run/nsu-demo/backend.env)
#   NSU_WATCH_ENABLED   켜기 파일 (기본 /etc/nsu-demo/marker-watch.enabled)
#   NSU_STATE_DIR       알림 상태 폴더 (기본 /var/lib/nsu-demo)
#   NSU_REDIS_CLI       redis-cli 명령 (기본 redis-cli)
#   NSU_REDIS_TLS_ARGS  TLS 인수 (기본 "--tls --cacertdir /etc/ssl/certs")
#   NSU_STOP_CMD        backend 정지 명령 (기본 "docker compose -f /opt/nsu-demo/compose.yaml stop backend")
#   NSU_ALERT_DRY_RUN   1이면 Slack에 보내지 않고 보낼 문장만 출력 (로컬 시험용)
set -euo pipefail

ENV_FILE="${NSU_ENV_FILE:-/run/nsu-demo/backend.env}"
ENABLED_FILE="${NSU_WATCH_ENABLED:-/etc/nsu-demo/marker-watch.enabled}"
STATE_DIR="${NSU_STATE_DIR:-/var/lib/nsu-demo}"
read -r -a REDIS_CLI <<< "${NSU_REDIS_CLI:-redis-cli}"
read -r -a TLS_ARGS <<< "${NSU_REDIS_TLS_ARGS:---tls --cacertdir /etc/ssl/certs}"
read -r -a STOP_CMD <<< "${NSU_STOP_CMD:-docker compose -f /opt/nsu-demo/compose.yaml stop backend}"
MARKER_KEY="ops:restart-marker"
TRIPPED="$STATE_DIR/marker-watch.tripped"

log() { echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) marker-watch: $*"; }

# 환경 파일에서 KEY=값 한 줄을 읽는다. 파일을 셸로 실행하지 않는다(source 하지 않음).
env_value() {
  local line
  line="$(grep -m1 -E "^$1=" "$ENV_FILE" 2>/dev/null || true)"
  printf '%s' "${line#*=}"
}

if [[ ! -e "$ENABLED_FILE" ]]; then
  exit 0
fi
if [[ ! -r "$ENV_FILE" ]]; then
  log "환경 파일을 읽을 수 없어 건너뜀 ($ENV_FILE)"
  exit 0
fi

host="$(env_value REDIS_HOST)"
port="$(env_value REDIS_PORT)"
port="${port:-6379}"
REDISCLI_AUTH="$(env_value SPRING_DATA_REDIS_PASSWORD)"
export REDISCLI_AUTH
if [[ -z "$host" ]]; then
  log "REDIS_HOST가 없어 건너뜀"
  exit 0
fi

if ! reply="$("${REDIS_CLI[@]}" "${TLS_ARGS[@]}" -h "$host" -p "$port" --no-auth-warning EXISTS "$MARKER_KEY" 2>/dev/null)"; then
  log "Redis 연결 실패, 건너뜀"
  exit 0
fi

case "$reply" in
  1)
    if [[ -e "$TRIPPED" ]]; then
      rm -f "$TRIPPED"
      log "표지 키가 다시 있음. 알림 상태를 지움"
    fi
    exit 0
    ;;
  0) ;;
  *)
    # NOAUTH 등 오류 응답. 연결 실패와 같이 다룬다.
    log "알 수 없는 응답, 건너뜀"
    exit 0
    ;;
esac

log "표지 키 없음. backend를 멈춤"
stop_result="성공"
if ! "${STOP_CMD[@]}" >/dev/null 2>&1; then
  stop_result="실패(직접 확인 필요)"
  log "backend 정지 실패"
fi

if [[ -e "$TRIPPED" ]]; then
  exit 0
fi

text="[시연 서버] Redis 재가동 표지 키(${MARKER_KEY})가 없습니다. Redis가 다시 시작된 것으로 보고 backend를 멈췄습니다(정지 ${stop_result}). runbook docs/runbook/demo_deployment.md §3.4 'Redis 재가동 절차'를 1번부터 해 주세요. ($(date '+%Y-%m-%d %H:%M %Z'))"

if [[ "${NSU_ALERT_DRY_RUN:-0}" == 1 ]]; then
  echo "ALERT: $text"
else
  webhook="$(env_value VERIFICATION_SLACK_WEBHOOK_URL)"
  if [[ -z "$webhook" ]]; then
    # 알림을 못 보냈으면 보낸 것으로 기록하지 않는다(주소를 넣은 뒤 다음 실행에서 알린다)
    log "webhook 주소가 없어 알리지 못함"
    exit 0
  else
    payload="$(printf '%s' "$text" | python3 -c 'import json,sys; print(json.dumps({"text": sys.stdin.read()}))')"
    # 주소는 명령 인수에 넣지 않고 curl 설정으로 표준 입력에서 넘긴다
    if ! printf 'url = "%s"\n' "$webhook" | curl -sS -m 10 -o /dev/null -f -K - \
        -H 'Content-Type: application/json' --data "$payload"; then
      log "Slack 알림 실패"
      exit 0
    fi
  fi
fi

mkdir -p "$STATE_DIR"
: > "$TRIPPED"
log "알림을 보냄"
