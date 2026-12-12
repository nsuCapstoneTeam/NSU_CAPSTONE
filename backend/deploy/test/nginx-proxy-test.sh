#!/usr/bin/env bash
# 시연 nginx의 /api 프록시·차단·로그 설정 로컬 시험(NSU-152): N2·N4·N8·L2·L3. 가짜 upstream(nginx)을 backend라는 이름으로 둔다.
#
#   backend/deploy/test/nginx-proxy-test.sh
#
# 환경 변수
#   CURL     OpenSSL 기반 curl (예: CURL=/opt/homebrew/opt/curl/bin/curl)
#   OPENSSL  openssl 실행 파일
#   NGINX_IMAGE  기본 nginx:1.30.8-alpine
# 시험하지 못하는 것: upstream 소켓을 못 만드는 자원 고갈(worker_rlimit_nofile) 시나리오, 실제 backend 응답(가짜 upstream이 대신한다).
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
CURL="${CURL:-curl}"
OPENSSL="${OPENSSL:-openssl}"
NGINX_IMAGE="${NGINX_IMAGE:-nginx:1.30.8-alpine}"
DOMAIN=demo.test
ID="$$"
NET="nsu-proxy-net-$ID"
PROXY="nsu-proxy-test-$ID"
UP="nsu-up-test-$ID"

TMP="$(mktemp -d)"
cleanup() {
  docker rm -f "$PROXY" "$UP" >/dev/null 2>&1 || true
  docker network rm "$NET" >/dev/null 2>&1 || true
  rm -rf "$TMP"
}
trap cleanup EXIT

fails=0
check() {
  if [[ "$2" == "$3" ]]; then echo "  통과  $1 ($3)"; else echo "  실패  $1 (기대 $2, 실제 $3)"; fails=$((fails + 1)); fi
}
quiet() {
  local log="$TMP/quiet.log" rc=0
  "$@" >"$log" 2>&1 || rc=$?
  if (( rc != 0 )); then echo "  실패  종료 코드 $rc: $*" >&2; cat "$log" >&2; exit 1; fi
}

echo "== 준비"
export NSU_CA_DIR="$TMP/ca" OPENSSL
NSU_CA_PASS="$("$OPENSSL" rand -hex 16)"; export NSU_CA_PASS
NSU_P12_PASS="$("$OPENSSL" rand -hex 16)"; export NSU_P12_PASS
quiet "$HERE/ca/team-ca.sh" init
quiet "$HERE/ca/team-ca.sh" issue alice
mkdir -p "$TMP/tls" "$TMP/client-ca" "$TMP/access" "$TMP/up"
quiet "$OPENSSL" req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 1 \
  -subj "/CN=$DOMAIN" -addext "subjectAltName=DNS:$DOMAIN" \
  -keyout "$TMP/tls/privkey.pem" -out "$TMP/tls/fullchain.pem"
cp "$NSU_CA_DIR/ca.crt" "$NSU_CA_DIR/crl.pem" "$TMP/client-ca/"
cp "$HERE"/nginx/access/*.conf "$TMP/access/"
cp "$TMP/access/public.conf" "$TMP/access/current.conf"   # 이 시험은 접속 단계가 아니라 프록시를 본다. team은 마지막에 따로 본다.
mkdir -p "$TMP/html"
echo '<!doctype html><title>index-fallback</title>' > "$TMP/html/index.html"

# 가짜 upstream: 받은 전달 헤더를 본문에 돌려주고, Spring처럼 HSTS(includeSubDomains)와 X-Request-Id를 붙인다. 받은 경로를 기록한다.
cat > "$TMP/up/default.conf" <<'CONF'
log_format up '$uri';
server {
    listen 8080;
    access_log /var/log/nginx/up.log up;
    client_max_body_size 100m;
    location / {
        add_header X-Request-Id fake-request-id always;
        add_header Strict-Transport-Security "max-age=31536000 ; includeSubDomains" always;
        default_type text/plain;
        return 200 "xff=$http_x_forwarded_for|proto=$http_x_forwarded_proto|host=$http_x_forwarded_host|fwd=$http_forwarded|ssl=$http_x_forwarded_ssl";
    }
}
CONF
chmod -R a+rX "$TMP"

docker network create "$NET" >/dev/null
start_up() {
  docker rm -f "$UP" >/dev/null 2>&1 || true
  docker run -d --name "$UP" --network "$NET" --network-alias backend \
    -v "$TMP/up/default.conf:/etc/nginx/conf.d/default.conf:ro" "$NGINX_IMAGE" >/dev/null
  sleep 1
}

echo "== backend 없이 nginx 시작"
docker run -d --name "$PROXY" --network "$NET" -p 127.0.0.1::80 -p 127.0.0.1::443 \
  -e NSU_DEMO_DOMAIN="$DOMAIN" \
  -v "$HERE/nginx/demo.conf.template:/etc/nginx/templates/default.conf.template:ro" \
  -v "$HERE/nginx/forwarded-headers.conf:/etc/nginx/forwarded-headers.conf:ro" \
  -v "$TMP/tls:/etc/nginx/tls:ro" -v "$TMP/client-ca:/etc/nginx/client-ca:ro" \
  -v "$TMP/access:/etc/nginx/access:ro" -v "$TMP/html:/usr/share/nginx/html:ro" \
  -v "$HERE/nginx/privacy:/usr/share/nginx/privacy:ro" "$NGINX_IMAGE" >/dev/null
P80="$(docker port "$PROXY" 80/tcp | head -1 | sed 's/.*://')"
P443="$(docker port "$PROXY" 443/tcp | head -1 | sed 's/.*://')"
for _ in $(seq 1 30); do docker exec "$PROXY" nginx -t >/dev/null 2>&1 && break; sleep 0.5; done
sleep 1
check "nginx -t" 0 "$(docker exec "$PROXY" nginx -t >/dev/null 2>&1; echo $?)"
check "nginx 실행 중(backend 없음)" running "$(docker inspect -f '{{.State.Status}}' "$PROXY")"

alice=(--cert "$NSU_CA_DIR/issued/alice/client.crt" --key "$NSU_CA_DIR/issued/alice/client.key")
curlx() { "$CURL" -s --resolve "$DOMAIN:$P443:127.0.0.1" --cacert "$TMP/tls/fullchain.pem" "${alice[@]}" "$@" || true; }
code() { local path="$1"; shift; curlx -o /dev/null -w '%{http_code}' "$@" "https://$DOMAIN:$P443$path"; }
body() { local path="$1"; shift; curlx "$@" "https://$DOMAIN:$P443$path"; }
headers() { local path="$1"; shift; curlx -o /dev/null -D - "$@" "https://$DOMAIN:$P443$path" | tr -d '\r'; }

check "backend 없으면 502" 502 "$(code /api/v1/x)"
start_up
check "backend가 늦게 떠도 nginx 재시작 없이 200" 200 "$(code /api/v1/x)"
start_up   # 컨테이너를 다시 만들어 IP가 바뀐다
sleep 11   # resolver valid=10s
check "backend를 다시 만들어도 200(옛 IP를 쥐지 않음)" 200 "$(code /api/v1/x)"

echo "== N2 전달 헤더"
b="$(body /api/v1/x -H 'X-Forwarded-For: 1.2.3.4' -H 'Forwarded: for=1.2.3.4' -H 'X-Forwarded-Proto: http' -H 'X-Forwarded-Host: evil.test' -H 'X-Forwarded-Ssl: off')"
check "위조한 X-Forwarded-For를 덮어씀" 0 "$(printf '%s' "$b" | grep -c '1\.2\.3\.4' || true)"
check "X-Forwarded-Proto를 nginx 값으로" 1 "$(printf '%s' "$b" | grep -c 'proto=https|' || true)"
check "X-Forwarded-Host를 nginx 값으로" 1 "$(printf '%s' "$b" | grep -c "host=$DOMAIN|" || true)"
check "Forwarded 제거" 1 "$(printf '%s' "$b" | grep -c 'fwd=|' || true)"
check "X-Forwarded-Ssl 제거" 1 "$(printf '%s' "$b" | grep -c 'ssl=$' || true)"
check "X-Forwarded-For는 접속자 주소 하나" 1 "$(printf '%s' "$b" | grep -c -E '^xff=[0-9.]+\|' || true)"

echo "== N2 알 수 없는 Host"
check "SNI는 맞고 Host만 다른 요청은 421(HTTP/2) 또는 연결 닫힘" 421 "$(code /api/v1/x -H 'Host: evil.test')"
check "다른 SNI는 핸드셰이크 거절(인증서 검증 끔)" 000 "$("$CURL" -sk -o /dev/null -w '%{http_code}' --resolve "evil.test:$P443:127.0.0.1" "https://evil.test:$P443/" || true)"
check "80번의 다른 Host는 연결을 닫음" 000 "$("$CURL" -s -o /dev/null -w '%{http_code}' -H 'Host: evil.test' "http://127.0.0.1:$P80/" || true)"
check "80번의 이 도메인은 301" 301 "$("$CURL" -s -o /dev/null -w '%{http_code}' -H "Host: $DOMAIN" "http://127.0.0.1:$P80/" || true)"

echo "== N8 문서·actuator 차단"
: > /dev/null
docker exec "$UP" sh -c ': > /var/log/nginx/up.log'
for path in /v3/api-docs /v3/api-docs.yaml /v3/api-docs/swagger-config /scalar /scalar/scalar.js /actuator /actuator/health /actuator/health/liveness; do
  check "$path 404" 404 "$(code "$path")"
done
check "차단한 경로는 upstream에 가지 않음" 0 "$(docker exec "$UP" sh -c 'grep -c -E "api-docs|scalar|actuator" /var/log/nginx/up.log || true')"
check "그 밖의 /api는 upstream으로" 200 "$(code /api/v1/auth/login)"

echo "== HSTS 한 개"
h="$(headers /api/v1/x)"
check "/api 응답의 HSTS는 하나" 1 "$(printf '%s\n' "$h" | grep -ci '^strict-transport-security:')"
check "/api 응답의 HSTS 값(includeSubDomains 없음)" "strict-transport-security: max-age=31536000" "$(printf '%s\n' "$h" | grep -i '^strict-transport-security:')"
h="$(headers /)"
check "화면 응답의 HSTS는 하나" 1 "$(printf '%s\n' "$h" | grep -ci '^strict-transport-security:')"
check "화면 응답 Referrer-Policy(L3)" "referrer-policy: no-referrer" "$(printf '%s\n' "$h" | grep -i '^referrer-policy:')"
check "인증서 없는 요청에도 HSTS(public 단계)" 1 "$("$CURL" -s -o /dev/null -D - --resolve "$DOMAIN:$P443:127.0.0.1" --cacert "$TMP/tls/fullchain.pem" "https://$DOMAIN:$P443/api/v1/x" | grep -ci '^strict-transport-security:' || true)"

echo "== 화면 폴백(F2)"
check "모르는 경로는 index.html" 1 "$(body '/events/42?code=FAKE-SPA-CODE' | grep -c index-fallback)"
check "/api 아래 모르는 경로는 폴백이 아니라 upstream 응답" 0 "$(body /api/nope | grep -c index-fallback || true)"

echo "== N4 본문 크기"
head -c $((2 * 1024 * 1024)) /dev/zero > "$TMP/2m.bin"
head -c $((10 * 1024 * 1024 + 1024)) /dev/zero > "$TMP/10m.bin"
head -c $((12 * 1024 * 1024)) /dev/zero > "$TMP/12m.bin"
head -c $((35 * 1024 * 1024)) /dev/zero > "$TMP/35m.bin"
head -c $((38 * 1024 * 1024)) /dev/zero > "$TMP/38m.bin"
check "/api 2MiB는 413" 413 "$(code /api/v1/x -X POST --data-binary @"$TMP/2m.bin")"
check "업로드 POST /api/v1/me/music 35MiB 통과" 200 "$(code /api/v1/me/music -X POST --data-binary @"$TMP/35m.bin")"
check "업로드 PUT .../copyright-registration 35MiB 통과" 200 "$(code /api/v1/me/music/abc-1/copyright-registration -X PUT --data-binary @"$TMP/35m.bin")"
check "업로드 38MiB는 413" 413 "$(code /api/v1/me/music -X POST --data-binary @"$TMP/38m.bin")"
check "다른 /me/music 하위 경로는 1m" 413 "$(code /api/v1/me/music/abc-1 -X PUT --data-binary @"$TMP/2m.bin")"
check "프로필 사진 PUT 10MiB+1KiB 통과" 200 "$(code /api/v1/me/profile-image -X PUT --data-binary @"$TMP/10m.bin")"
check "프로필 사진 12MiB는 413" 413 "$(code /api/v1/me/profile-image -X PUT --data-binary @"$TMP/12m.bin")"
check "프로필 사진 경로 뒤에 /가 붙으면 1m" 413 "$(code /api/v1/me/profile-image/ -X PUT --data-binary @"$TMP/2m.bin")"
conf="$(docker exec "$PROXY" nginx -T 2>/dev/null)"
check "설정: client_body_timeout 10s는 /api/ 계열에" 5 "$(printf '%s' "$conf" | grep -c 'client_body_timeout 10s')"
check "설정: proxy_read_timeout 150s는 업로드 두 곳에" 2 "$(printf '%s' "$conf" | grep -c 'proxy_read_timeout 150s')"
check "설정: proxy_request_buffering을 끄지 않음" 0 "$(printf '%s' "$conf" | grep -c 'proxy_request_buffering' || true)"

echo "== L2·L3 로그"
docker exec "$UP" sh -c ': > /var/log/nginx/up.log'
code '/api/v1/x?code=FAKE-LOG-CODE&state=FAKE-STATE' -H 'Referer: https://demo.test/r?code=FAKE-REFERER' >/dev/null
docker stop "$UP" >/dev/null
cb="$(code '/api/v1/auth/oauth/callback/google?code=FAKE-CB-CODE&state=FAKE-CB-STATE')"
check "upstream이 없으면 OAuth 콜백은 게이트웨이 오류(502 또는 504)" 1 "$([[ "$cb" == 502 || "$cb" == 504 ]] && echo 1 || echo 0)"
check "upstream이 없으면 YouTube 콜백은 502" 502 "$(code '/api/v1/external-accounts/oauth/callback/youtube?code=FAKE-YT-CODE&state=FAKE-YT-STATE')"
check "upstream이 없으면 /api도 502" 502 "$(code '/api/v1/x?code=FAKE-API-CODE')"
check "upstream이 없으면 게시판 목록도 502" 502 "$(code '/api/v1/board-posts?q=FAKE-BOARD-QUERY')"
sleep 1
logs="$(docker logs "$PROXY" 2>&1)"
check "양성 대조: 일반 /api 502 오류 줄에는 값이 남음(error_log /dev/null이 콜백에만 걸림)" 1 "$([[ "$(printf '%s' "$logs" | grep -c FAKE-API-CODE || true)" -ge 1 ]] && echo 1 || echo 0)"
for v in FAKE-LOG-CODE FAKE-STATE FAKE-REFERER FAKE-CB-CODE FAKE-CB-STATE FAKE-YT-CODE FAKE-YT-STATE FAKE-SPA-CODE FAKE-BOARD-QUERY; do
  check "로그에 $v 없음" 0 "$(printf '%s' "$logs" | grep -c -- "$v" || true)"
done
line="$(printf '%s\n' "$logs" | grep -E ' GET /api/v1/x 200 ' | head -1)"
echo "  (확인한 접근 로그 줄: $line)"
check "접근 로그에 상태·upstream 상태·처리 시간·요청 ID(L2)" 1 "$(printf '%s' "$line" | grep -c -E '^[0-9T:+-]+ GET /api/v1/x 200 200 [0-9.]+ fake-request-id$' || true)"
check "접근 로그에 쿼리·Referer 없음" 0 "$(printf '%s' "$line" | grep -c -E '\?|Referer|https://' || true)"
check "콜백 오류 줄에도 같은 형식" 1 "$(printf '%s\n' "$logs" | grep -c -E ' GET /api/v1/auth/oauth/callback/google 50[24] (50[24]|-) [0-9.]+ -$' || true)"
check "응답의 X-Request-Id는 하나(nginx가 더하지 않음)" 1 "$(start_up; sleep 11; headers /api/v1/x | grep -ci '^x-request-id:')"

echo "== 팀 전용 단계에서도 /api는 막힘"
cp "$TMP/access/team.conf" "$TMP/access/current.conf"
docker exec "$PROXY" nginx -s reload >/dev/null 2>&1; sleep 2
check "인증서 없는 /api는 403" 403 "$("$CURL" -s -o /dev/null -w '%{http_code}' --resolve "$DOMAIN:$P443:127.0.0.1" --cacert "$TMP/tls/fullchain.pem" "https://$DOMAIN:$P443/api/v1/x" || true)"
check "인증서 있는 /api는 200" 200 "$(code /api/v1/x)"

echo
if (( fails > 0 )); then echo "실패 ${fails}건"; exit 1; fi
echo "모두 통과"
