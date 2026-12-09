#!/usr/bin/env bash
# 재가동 표지 키 감시의 로컬 시험(NSU-151). AWS 없이 Docker로 확인한다.
# TLS와 비밀번호를 켠 Valkey, 가짜 backend 컨테이너, 로컬 webhook 수신기를 띄워 감시 스크립트를 돌린다.
#
#   backend/deploy/test/restart-marker-watch-test.sh
#
# 환경 변수
#   OPENSSL        openssl 실행 파일
#   VALKEY_IMAGE   기본 valkey/valkey:8-alpine (ElastiCache Valkey 8 계열)
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
OPENSSL="${OPENSSL:-openssl}"
VALKEY_IMAGE="${VALKEY_IMAGE:-valkey/valkey:8-alpine}"
VK="nsu-valkey-test-$$"
BE="nsu-backend-fake-$$"
WATCH="$HERE/ec2/restart-marker-watch.sh"

TMP="$(mktemp -d)"
hook_pid=""
cleanup() {
  docker rm -f "$VK" "$BE" >/dev/null 2>&1 || true
  [[ -n "$hook_pid" ]] && kill "$hook_pid" 2>/dev/null || true
  rm -rf "$TMP"
}
trap cleanup EXIT

fails=0
check() {
  if [[ "$2" == "$3" ]]; then echo "  통과  $1 ($3)"; else echo "  실패  $1 (기대 $2, 실제 $3)"; fails=$((fails + 1)); fi
}

PASS="$("$OPENSSL" rand -hex 16)"

echo "== TLS·비밀번호를 켠 Valkey"
mkdir -p "$TMP/tls" "$TMP/state"
"$OPENSSL" req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 1 \
  -subj "/CN=valkey" -addext "subjectAltName=IP:127.0.0.1" \
  -keyout "$TMP/tls/key.pem" -out "$TMP/tls/cert.pem" 2>/dev/null
chmod -R a+rX "$TMP"
printf 'requirepass %s\n' "$PASS" > "$TMP/valkey.conf"
chmod a+r "$TMP/valkey.conf"
docker run -d --name "$VK" -v "$TMP/tls:/tls:ro" -v "$TMP/valkey.conf:/etc/valkey.conf:ro" "$VALKEY_IMAGE" \
  valkey-server /etc/valkey.conf --port 0 --tls-port 6379 \
  --tls-cert-file /tls/cert.pem --tls-key-file /tls/key.pem --tls-ca-cert-file /tls/cert.pem \
  --tls-auth-clients no --save '' --appendonly no >/dev/null
docker run -d --name "$BE" alpine sleep 600 >/dev/null

vk() { docker exec -e REDISCLI_AUTH="$PASS" "$VK" valkey-cli --tls --cacert /tls/cert.pem --no-auth-warning "$@"; }
for _ in $(seq 1 30); do [[ "$(vk PING 2>/dev/null)" == PONG ]] && break; sleep 0.3; done

echo "== 로컬 webhook 수신기"
HOOK_PORT="$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')"
cat > "$TMP/hook.py" <<'PY'
import http.server, sys
out = sys.argv[2]
class H(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        with open(out, "ab") as f:
            f.write(body + b"\n")
        self.send_response(200); self.end_headers(); self.wfile.write(b"ok")
    def log_message(self, *a): pass
http.server.HTTPServer(("127.0.0.1", int(sys.argv[1])), H).serve_forever()
PY
python3 "$TMP/hook.py" "$HOOK_PORT" "$TMP/hook.out" &
hook_pid=$!
# 수신기가 포트를 열 때까지 기다린다(고정 대기는 부하가 있으면 모자란다)
for _ in $(seq 1 50); do
  (exec 3<>"/dev/tcp/127.0.0.1/$HOOK_PORT") 2>/dev/null && break
  sleep 0.1
done

write_env() { # 비밀번호
  cat > "$TMP/backend.env" <<EOF
REDIS_HOST=127.0.0.1
REDIS_PORT=6379
SPRING_DATA_REDIS_PASSWORD=$1
VERIFICATION_SLACK_WEBHOOK_URL=http://127.0.0.1:$HOOK_PORT/hook-secret-path
EOF
}
write_env "$PASS"

run_watch() {
  NSU_ENV_FILE="$TMP/backend.env" \
  NSU_WATCH_ENABLED="$TMP/enabled" \
  NSU_STATE_DIR="$TMP/state" \
  NSU_REDIS_CLI="docker exec -i -e REDISCLI_AUTH $VK valkey-cli" \
  NSU_REDIS_TLS_ARGS="--tls --cacert /tls/cert.pem" \
  NSU_STOP_CMD="docker stop -t 1 $BE" \
  "$WATCH"
}
backend_running() { docker inspect -f '{{.State.Running}}' "$BE"; }
alerts() { [[ -f "$TMP/hook.out" ]] && grep -c . "$TMP/hook.out" || echo 0; }

echo "== 대체 확인 4: 비밀번호 없는 PING"
check "NOAUTH로 거절" 1 "$(docker exec "$VK" valkey-cli --tls --cacert /tls/cert.pem PING 2>&1 | grep -c NOAUTH)"

echo "== 감시 꺼짐(켜기 파일 없음)"
run_watch >/dev/null
check "표지 키가 없어도 backend 그대로" true "$(backend_running)"
check "알림 없음" 0 "$(alerts)"

echo "== 감시 켬, 표지 키 있음"
touch "$TMP/enabled"
vk SET ops:restart-marker 1 >/dev/null
run_watch >/dev/null
check "backend 그대로" true "$(backend_running)"
check "알림 없음" 0 "$(alerts)"

echo "== 표지 키 없음(Redis 재시작으로 데이터가 사라진 상황)"
vk DEL ops:restart-marker >/dev/null
out="$(run_watch)"
check "backend 멈춤" false "$(backend_running)"
check "알림 한 번" 1 "$(alerts)"
check "알림 본문이 JSON text" 1 "$(python3 -c 'import json,sys; d=json.loads(open(sys.argv[1]).readline()); print(int("ops:restart-marker" in d["text"] and "§3.4" in d["text"]))' "$TMP/hook.out")"
check "로그에 비밀번호 없음" 0 "$(printf '%s' "$out" | grep -c "$PASS" || true)"
check "로그에 webhook 주소 없음" 0 "$(printf '%s' "$out" | grep -c 'hook-secret-path' || true)"

echo "== 다음 분에 다시 실행"
docker start "$BE" >/dev/null
run_watch >/dev/null
check "backend 다시 멈춤" false "$(backend_running)"
check "알림은 되풀이하지 않음" 1 "$(alerts)"

echo "== 재가동 절차로 표지 키를 다시 넣음"
vk SET ops:restart-marker 1 >/dev/null
run_watch >/dev/null
check "알림 상태 지움" no "$([[ -e "$TMP/state/marker-watch.tripped" ]] && echo yes || echo no)"

echo "== webhook 주소가 아직 없음(알림을 못 보냈으면 보낸 것으로 기록하지 않는다)"
docker start "$BE" >/dev/null
vk DEL ops:restart-marker >/dev/null
grep -v '^VERIFICATION_SLACK_WEBHOOK_URL=' "$TMP/backend.env" > "$TMP/backend.env.nohook"
cp "$TMP/backend.env.nohook" "$TMP/backend.env"
run_watch >/dev/null
check "backend는 멈춤" false "$(backend_running)"
check "알림 상태를 만들지 않음" no "$([[ -e "$TMP/state/marker-watch.tripped" ]] && echo yes || echo no)"
write_env "$PASS"
docker start "$BE" >/dev/null
run_watch >/dev/null
check "주소를 넣은 뒤 알림이 감" 2 "$(alerts)"

echo "== 비밀번호가 틀림(오류 응답)"
docker start "$BE" >/dev/null
vk DEL ops:restart-marker >/dev/null
write_env "wrong-password"
run_watch >/dev/null
check "backend 그대로" true "$(backend_running)"
write_env "$PASS"

echo "== Redis 연결 안 됨(위 비밀번호 오류 1번에 이어 연속 실패)"
docker stop -t 1 "$VK" >/dev/null
run_watch >/dev/null
check "backend 그대로" true "$(backend_running)"
check "연속 2번째에는 알림 없음" 2 "$(alerts)"
run_watch >/dev/null
check "연속 3번째에 알림 한 번" 3 "$(alerts)"
check "연결 실패 알림 본문" 1 "$(tail -n 1 "$TMP/hook.out" | python3 -c 'import json,sys; print(int("연속 3번" in json.loads(sys.stdin.readline())["text"]))')"
run_watch >/dev/null
check "그 뒤에는 되풀이하지 않음" 3 "$(alerts)"
check "backend 그대로(알림 뒤에도)" true "$(backend_running)"

echo "== Redis가 돌아옴(횟수와 알림 상태를 지움)"
docker start "$VK" >/dev/null
for _ in $(seq 1 30); do [[ "$(vk PING 2>/dev/null)" == PONG ]] && break; sleep 0.3; done
vk SET ops:restart-marker 1 >/dev/null
run_watch >/dev/null
check "연속 실패 횟수 파일이 지워짐" no "$([[ -e "$TMP/state/marker-watch.connfail" || -e "$TMP/state/marker-watch.connfail.notified" ]] && echo yes || echo no)"

echo
if (( fails > 0 )); then echo "실패 ${fails}건"; exit 1; fi
echo "모두 통과"
