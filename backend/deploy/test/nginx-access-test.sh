#!/usr/bin/env bash
# 시연 nginx 설정의 로컬 시험(NSU-151). AWS 없이 Docker로 확인한다.
# 시험용 CA·서버 인증서를 임시 폴더에 만들고, 세 단계를 바꿔 가며 curl 응답을 본다.
#
#   backend/deploy/test/nginx-access-test.sh
#
# 환경 변수
#   CURL     OpenSSL 기반 curl (macOS 기본 curl은 PEM 클라이언트 인증서를 못 쓸 수 있다.
#            예: CURL=/opt/homebrew/opt/curl/bin/curl)
#   OPENSSL  openssl 실행 파일
#   NGINX_IMAGE  기본 nginx:1.30.8-alpine
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
CURL="${CURL:-curl}"
# 응답이 없을 때 무한정 기다리지 않고, 환경의 프록시 설정(https_proxy 등)을 타지 않는다
CURL_OPTS=(--max-time 15 --noproxy '*')
OPENSSL="${OPENSSL:-openssl}"
NGINX_IMAGE="${NGINX_IMAGE:-nginx:1.30.8-alpine}"
DOMAIN=demo.test
NAME="nsu-nginx-test-$$"

TMP="$(mktemp -d)"
cleanup() {
  docker rm -f "$NAME" >/dev/null 2>&1 || true
  rm -rf "$TMP"
}
trap cleanup EXIT

fails=0
check() { # 설명, 기대값, 실제값
  if [[ "$2" == "$3" ]]; then
    echo "  통과  $1 ($3)"
  else
    echo "  실패  $1 (기대 $2, 실제 $3)"
    fails=$((fails + 1))
  fi
}

# 출력은 숨기되 실패하면 stderr까지 보여 주고 멈춘다(원인을 볼 수 있게)
quiet() {
  local log="$TMP/quiet.log" rc=0
  "$@" >"$log" 2>&1 || rc=$?
  if (( rc != 0 )); then
    echo "  실패  종료 코드 $rc: $*" >&2
    cat "$log" >&2
    exit 1
  fi
}

echo "== 시험용 인증서 만들기"
export NSU_CA_DIR="$TMP/ca" OPENSSL
NSU_CA_PASS="$("$OPENSSL" rand -hex 16)"; export NSU_CA_PASS
NSU_P12_PASS="$("$OPENSSL" rand -hex 16)"; export NSU_P12_PASS
quiet "$HERE/ca/team-ca.sh" init
quiet "$HERE/ca/team-ca.sh" issue alice
quiet "$HERE/ca/team-ca.sh" issue bob
quiet "$HERE/ca/team-ca.sh" revoke bob

mkdir -p "$TMP/tls" "$TMP/client-ca" "$TMP/access"
quiet "$OPENSSL" req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 1 \
  -subj "/CN=$DOMAIN" -addext "subjectAltName=DNS:$DOMAIN" \
  -keyout "$TMP/tls/privkey.pem" -out "$TMP/tls/fullchain.pem"
cp "$NSU_CA_DIR/ca.crt" "$NSU_CA_DIR/crl.pem" "$TMP/client-ca/"
cp "$HERE"/nginx/access/*.conf "$TMP/access/"
cp "$TMP/access/team.conf" "$TMP/access/current.conf"
chmod -R a+rX "$TMP"

echo "== nginx 띄우기 ($NGINX_IMAGE)"
docker run -d --name "$NAME" \
  -p 127.0.0.1::80 -p 127.0.0.1::443 \
  -e NSU_DEMO_DOMAIN="$DOMAIN" \
  -v "$HERE/nginx/demo.conf.template:/etc/nginx/templates/default.conf.template:ro" \
  -v "$HERE/nginx/forwarded-headers.conf:/etc/nginx/forwarded-headers.conf:ro" \
  -v "$TMP/tls:/etc/nginx/tls:ro" \
  -v "$TMP/client-ca:/etc/nginx/client-ca:ro" \
  -v "$TMP/access:/etc/nginx/access:ro" \
  -v "$HERE/nginx/html:/usr/share/nginx/html:ro" \
  -v "$HERE/nginx/privacy:/usr/share/nginx/privacy:ro" \
  "$NGINX_IMAGE" >/dev/null

P80="$(docker port "$NAME" 80/tcp | head -1 | sed 's/.*://')"
P443="$(docker port "$NAME" 443/tcp | head -1 | sed 's/.*://')"
# 설정 검사가 아니라 실제 HTTPS 응답(team 단계, 인증서 없음 = 403)이 올 때까지 기다린다
ready=0
for _ in $(seq 1 60); do
  if [[ "$("$CURL" "${CURL_OPTS[@]}" -s -o /dev/null -w '%{http_code}' --resolve "$DOMAIN:$P443:127.0.0.1" \
      --cacert "$TMP/tls/fullchain.pem" "https://$DOMAIN:$P443/" || true)" == 403 ]]; then ready=1; break; fi
  sleep 0.5
done
if (( ready == 0 )); then
  echo "  실패  nginx가 30초 안에 HTTPS 요청에 응답하지 않았습니다" >&2
  docker logs "$NAME" 2>&1 | tail -20 >&2
  exit 1
fi

alice=(--cert "$NSU_CA_DIR/issued/alice/client.crt" --key "$NSU_CA_DIR/issued/alice/client.key")
bob=(--cert "$NSU_CA_DIR/issued/bob/client.crt" --key "$NSU_CA_DIR/issued/bob/client.key")

code() { # 경로, curl 추가 인수...
  local path="$1"; shift
  "$CURL" "${CURL_OPTS[@]}" -s -o /dev/null -w '%{http_code}' --resolve "$DOMAIN:$P443:127.0.0.1" \
    --cacert "$TMP/tls/fullchain.pem" "$@" "https://$DOMAIN:$P443$path" || true
}

header() { # 경로, 헤더 이름, curl 추가 인수...
  local path="$1" name="$2"; shift 2
  "$CURL" "${CURL_OPTS[@]}" -s -o /dev/null -D - --resolve "$DOMAIN:$P443:127.0.0.1" \
    --cacert "$TMP/tls/fullchain.pem" "$@" "https://$DOMAIN:$P443$path" \
    | tr -d '\r' | awk -v n="$(echo "$name" | tr '[:upper:]' '[:lower:]')" \
      'BEGIN{FS=": "} tolower($1)==n {print $2}'
}

stage() {
  NSU_ACCESS_DIR="$TMP/access" NSU_NGINX_EXEC="docker exec $NAME" \
    "$HERE/nginx/set-access-stage.sh" "$1" >/dev/null 2>&1 || { echo "  실패  단계 바꾸기 $1"; fails=$((fails + 1)); }
  sleep 1
}

echo "== 공통"
check "80번은 HTTPS로 넘긴다" 301 "$("$CURL" "${CURL_OPTS[@]}" -s -o /dev/null -w '%{http_code}' -H "Host: $DOMAIN" "http://127.0.0.1:$P80/a?b=1")"
check "넘기는 주소" "https://$DOMAIN/a?b=1" "$("$CURL" "${CURL_OPTS[@]}" -s -o /dev/null -w '%{redirect_url}' -H "Host: $DOMAIN" "http://127.0.0.1:$P80/a?b=1")"
check "HSTS(인증서 있음)" "max-age=31536000" "$(header / Strict-Transport-Security "${alice[@]}")"
check "HSTS(403에도)" "max-age=31536000" "$(header / Strict-Transport-Security)"
check "서버 버전 숨김" "nginx" "$(header / Server)"
check "TLS 1.2 연결" 403 "$(code / --tlsv1.2 --tls-max 1.2)"
check "TLS 1.3 연결" 403 "$(code / --tlsv1.3)"
# 참고: 시험하는 curl이 TLS 1.1을 아예 못 쓸 수도 있어 이 확인은 서버 설정의 증거로 약하다
check "TLS 1.1 거절(연결 안 됨)" "000" "$(code / --tlsv1.1 --tls-max 1.1)"

echo "== 팀 전용 (team)"
check "인증서 없음 /" 403 "$(code /)"
check "인증서 없음 /privacy" 403 "$(code /privacy)"
check "유효한 인증서 /" 200 "$(code / "${alice[@]}")"
check "폐기한 인증서 /" 400 "$(code / "${bob[@]}")"

echo "== 공개 (public)"
stage public
check "인증서 없음 /" 200 "$(code /)"
check "인증서 없음 /privacy (화면 경로)" 200 "$(code /privacy)"

echo "== 닫음 (closed)"
stage closed
check "인증서 없음 /" 403 "$(code /)"
check "인증서 없음 /privacy" 200 "$(code /privacy)"
check "인증서 없음 /privacy?x=1" 200 "$(code '/privacy?x=1')"
check "인증서 없음 /PRIVACY(대소문자 다름)는 막음" 403 "$(code /PRIVACY)"
check "인증서 없음 /privacy/" 403 "$(code /privacy/)"
check "인증서 없음 /a%20/privacy" 403 "$(code /a%20/privacy)"
check "인증서 없음 /privacy.html" 403 "$(code /privacy.html)"
check "/privacy 본문이 안내 페이지" 1 "$("$CURL" "${CURL_OPTS[@]}" -s --resolve "$DOMAIN:$P443:127.0.0.1" --cacert "$TMP/tls/fullchain.pem" "https://$DOMAIN:$P443/privacy" | grep -c '개인정보 처리방침 안내')"
check "유효한 인증서 /" 200 "$(code / "${alice[@]}")"

echo "== 팀 전용으로 되돌리기"
stage team
check "인증서 없음 /" 403 "$(code /)"
check "유효한 인증서 /" 200 "$(code / "${alice[@]}")"

echo "== 잘못된 단계 파일은 되돌린다"
printf '# 단계: broken\nthis is not nginx;\n' > "$TMP/access/broken.conf"
# 문법이 올바른 설정 파일이 있어도 등록되지 않은 이름이면 종료 코드 2로 거절한다
cp "$TMP/access/team.conf" "$TMP/access/unknown.conf"
unknown_code=0
NSU_ACCESS_DIR="$TMP/access" NSU_NGINX_EXEC="docker exec $NAME" \
  "$HERE/nginx/set-access-stage.sh" unknown >/dev/null 2>&1 || unknown_code=$?
check "알 수 없는 단계 이름 거절(종료 코드)" 2 "$unknown_code"
cp "$TMP/access/current.conf" "$TMP/current.before"
cp "$TMP/access/broken.conf" "$TMP/access/public.conf"
if NSU_ACCESS_DIR="$TMP/access" NSU_NGINX_EXEC="docker exec $NAME" \
    "$HERE/nginx/set-access-stage.sh" public >/dev/null 2>&1; then
  check "nginx -t 실패 때 멈춤" 실패 성공
else
  check "nginx -t 실패 때 멈춤" 실패 실패
fi
check "되돌린 뒤 단계" "# 단계: team" "$(head -1 "$TMP/access/current.conf")"
check "되돌린 뒤 설정 전체가 같음" 같음 "$(cmp -s "$TMP/current.before" "$TMP/access/current.conf" && echo 같음 || echo 다름)"
check "되돌린 뒤 인증서 없음 /" 403 "$(code /)"

echo "== reload가 실패하면 이전 단계로 되돌린다"
# 감싸는 명령: RELOAD_FAILS 파일의 숫자만큼 reload를 실패시킨 뒤에는 그대로 실행한다
cat > "$TMP/exec-wrap.sh" <<WRAP
#!/usr/bin/env bash
if [[ "\$*" == *"-s reload"* && -s "$TMP/reload-fails" ]]; then
  n="\$(cat "$TMP/reload-fails")"
  if (( n > 0 )); then echo \$((n - 1)) > "$TMP/reload-fails"; echo "가짜 reload 실패" >&2; exit 1; fi
fi
exec docker exec "\$@"
WRAP
chmod +x "$TMP/exec-wrap.sh"
cp "$TMP/access/closed.conf" "$TMP/closed.valid"
stage_wrapped() {
  NSU_ACCESS_DIR="$TMP/access" NSU_NGINX_EXEC="$TMP/exec-wrap.sh $NAME" \
    "$HERE/nginx/set-access-stage.sh" "$1" 2>&1 || true
}
echo 1 > "$TMP/reload-fails"
msg="$(stage_wrapped closed)"
check "reload가 한 번 실패해도 current.conf는 이전 단계" "# 단계: team" "$(head -1 "$TMP/access/current.conf")"
check "되돌렸다고 알림" 1 "$(printf '%s' "$msg" | grep -c '이전 단계(team)로 되돌렸습니다')"
echo 2 > "$TMP/reload-fails"
msg="$(stage_wrapped closed)"
check "되돌린 뒤 reload도 실패하면 단계를 알 수 없다고 알림" 1 "$(printf '%s' "$msg" | grep -c '접속 단계를 알 수 없으니')"
check "그때도 current.conf는 이전 단계" "# 단계: team" "$(head -1 "$TMP/access/current.conf")"
echo 0 > "$TMP/reload-fails"
sleep 1
check "복원 뒤 nginx는 팀 전용" 403 "$(code /)"

echo "== 단계 변경은 한 번에 하나만(잠금)"
lock_code=0
mkdir "$TMP/access/.stage.lock"; echo "$$" > "$TMP/access/.stage.lock/pid"
NSU_LOCK_TRIES=3 NSU_ACCESS_DIR="$TMP/access" NSU_NGINX_EXEC="docker exec $NAME" \
  "$HERE/nginx/set-access-stage.sh" closed >/dev/null 2>&1 || lock_code=$?
check "다른 호출이 잠금을 쥐고 있으면 그만둠(종료 코드 1)" 1 "$lock_code"
check "그만둔 호출은 남의 잠금을 지우지 않음" yes "$([[ -d "$TMP/access/.stage.lock" ]] && echo yes || echo no)"
check "그때 단계는 그대로" "# 단계: team" "$(head -1 "$TMP/access/current.conf")"
rm -rf "$TMP/access/.stage.lock"
# 죽은 프로세스가 남긴 잠금은 치우고 진행한다
mkdir "$TMP/access/.stage.lock"; echo 99999999 > "$TMP/access/.stage.lock/pid"
stage closed
check "죽은 프로세스의 잠금은 치우고 진행" "# 단계: closed" "$(head -1 "$TMP/access/current.conf")"
check "끝나면 잠금 폴더가 없음" no "$([[ -d "$TMP/access/.stage.lock" ]] && echo yes || echo no)"
stage team

echo
if (( fails > 0 )); then
  echo "실패 ${fails}건"
  docker logs "$NAME" 2>&1 | tail -20
  exit 1
fi
echo "모두 통과"
