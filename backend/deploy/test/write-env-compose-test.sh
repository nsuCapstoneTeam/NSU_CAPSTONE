#!/usr/bin/env bash
# 환경 파일 만들기와 Compose 뼈대의 로컬 시험(NSU-151). AWS 없이 가짜 aws 명령과 Docker로 확인한다.
#
#   backend/deploy/test/write-env-compose-test.sh
#
# 환경 변수
#   OPENSSL   openssl 실행 파일
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
OPENSSL="${OPENSSL:-openssl}"
TMP="$(mktemp -d)"
PROJ="nsu-compose-test-$$"
cleanup() {
  (cd "$TMP/proj" 2>/dev/null && docker compose -p "$PROJ" -f compose.yaml -f override.yaml down -v >/dev/null 2>&1) || true
  rm -rf "$TMP"
}
trap cleanup EXIT

fails=0
check() {
  if [[ "$2" == "$3" ]]; then echo "  통과  $1"; else echo "  실패  $1 (기대 [$2], 실제 [$3])"; fails=$((fails + 1)); fi
}

# 가짜 aws: Parameter Store 응답을 파일에서 읽는다. 호출 인수를 기록한다.
cat > "$TMP/fake-aws" <<'SH'
#!/usr/bin/env bash
echo "$*" >> "$FAKE_AWS_LOG"
cat "$FAKE_AWS_RESPONSE"
SH
chmod +x "$TMP/fake-aws"
export FAKE_AWS_LOG="$TMP/aws.log" FAKE_AWS_RESPONSE="$TMP/params.json"

SECRET='p$HOME`x`'"'"'q"=#z'
python3 - "$TMP/params.json" "$SECRET" <<'PY'
import json, sys
json.dump([
  ["/nsu-demo/REDIS_HOST", "cache.example"],
  ["/nsu-demo/POSTGRES_HOST", "db.example"],
  ["/nsu-demo/SPRING_DATA_REDIS_PASSWORD", sys.argv[2]],
  ["/nsu-demo/EMPTY_OK", ""],
  ["/nsu-demo/MUSIC_REGISTRY_DEMO_CLASSIFICATION", "음악"],
], open(sys.argv[1], "w", encoding="utf-8"), ensure_ascii=False)
PY

run_write() {
  LC_ALL=C NSU_ENV_FILE="$TMP/run/nsu-demo/backend.env" NSU_AWS_CLI="$TMP/fake-aws" \
    NSU_REQUIRED_KEYS="${NSU_REQUIRED_KEYS-POSTGRES_HOST REDIS_HOST SPRING_DATA_REDIS_PASSWORD}" "$HERE/ec2/write-env.sh"
}

echo "== 환경 파일 만들기"
out="$(run_write 2>&1)"
ENVF="$TMP/run/nsu-demo/backend.env"
# GNU stat에서 -f는 파일 시스템 조회라 실패해도 stdout에 출력한다. GNU(-c)를 먼저 시도한다
mode_of() { stat -c %a "$1" 2>/dev/null || stat -f %Lp "$1"; }
check "파일 권한 600" 600 "$(mode_of "$ENVF")"
check "폴더 권한 700" 700 "$(mode_of "$(dirname "$ENVF")")"
check "값을 그대로 씀" "SPRING_DATA_REDIS_PASSWORD=$SECRET" "$(grep '^SPRING_DATA_REDIS_PASSWORD=' "$ENVF")"
check "줄 수" 5 "$(wc -l < "$ENVF" | tr -d ' ')"
check "한글 값을 C 로캘에서도 그대로 씀" "MUSIC_REGISTRY_DEMO_CLASSIFICATION=음악" "$(grep '^MUSIC_REGISTRY_DEMO_CLASSIFICATION=' "$ENVF")"
check "화면에 비밀값 없음" 0 "$(printf '%s' "$out" | grep -cF "$SECRET" || true)"
check "복호화해서 읽음" 1 "$(grep -c -- '--with-decryption' "$TMP/aws.log")"
check "남은 임시 파일 없음" 0 "$(find "$(dirname "$ENVF")" -name '.backend.env.*' | wc -l | tr -d ' ')"

echo "== 감시 스크립트가 같은 값을 읽음"
check "env_value 방식" "$SECRET" "$(line="$(grep -m1 -E '^SPRING_DATA_REDIS_PASSWORD=' "$ENVF")"; printf '%s' "${line#*=}")"

echo "== 거절하고 이전 파일을 남김"
before="$(cat "$ENVF")"
python3 -c 'import json,sys; json.dump([["/nsu-demo/REDIS_HOST","x"]], open(sys.argv[1],"w"))' "$TMP/params.json"
if run_write >/dev/null 2>&1; then check "필요한 값이 없으면 실패" 실패 성공; else check "필요한 값이 없으면 실패" 실패 실패; fi
python3 -c 'import json,sys; json.dump([["/nsu-demo/REDIS_HOST","x"],["/nsu-demo/POSTGRES_HOST","y"],["/nsu-demo/SPRING_DATA_REDIS_PASSWORD","a\nB=1"]], open(sys.argv[1],"w"))' "$TMP/params.json"
if run_write >/dev/null 2>&1; then check "줄바꿈 값 거절" 실패 성공; else check "줄바꿈 값 거절" 실패 실패; fi
python3 -c 'import json,sys; json.dump([["/nsu-demo/lower","x"]], open(sys.argv[1],"w"))' "$TMP/params.json"
if run_write >/dev/null 2>&1; then check "변수 이름이 아닌 파라미터 거절" 실패 성공; else check "변수 이름이 아닌 파라미터 거절" 실패 실패; fi
check "실패해도 이전 파일 그대로" "$before" "$(cat "$ENVF")"
# 금지 값(S8·S11·L4·T42): 있으면 거절하고 이름만 알린다(값은 화면에 없다)
for bad in SPRING_FLYWAY_URL SPRING_FLYWAY_USER JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS LOG_LEVEL LOG_FORMAT APP_SCHEDULING_ENABLED NSU_LOGGING_LOCAL_MODE SPRING_APPLICATION_JSON LOGGING_FILE_NAME LOGGING_FILE_PATH LOGGING_CONFIG LOGGING_STRUCTURED_FORMAT_CONSOLE LOGGING_LEVEL_ROOT LOGGING_LEVEL_ORG_SPRINGFRAMEWORK LOGGING_LEVEL_COM_NSU_CAPSTONEX DEBUG TRACE MUSIC_AI_REGISTRATION_NOTIFY_ACTIVE_ENABLED MUSIC_AI_REGISTRATION_NOTIFYACTIVE_ENABLED; do
  python3 -c 'import json,sys; json.dump([["/nsu-demo/REDIS_HOST","x"],["/nsu-demo/POSTGRES_HOST","y"],["/nsu-demo/SPRING_DATA_REDIS_PASSWORD","z"],["/nsu-demo/"+sys.argv[2],"SECRET-VALUE-9"]], open(sys.argv[1],"w"))' "$TMP/params.json" "$bad"
  out="$(run_write 2>&1 || true)"
  check "금지 값 거절 [$bad]" 1 "$(printf '%s' "$out" | grep -c "두지 않는 값입니다: $bad")"
  check "  값이 화면에 없음" 0 "$(printf '%s' "$out" | grep -c 'SECRET-VALUE-9' || true)"
done
check "금지 값 거절 뒤에도 이전 파일 그대로" "$before" "$(cat "$ENVF")"
# 기본 필수 목록: 앞 3개만 있는 응답은 거절하고 빠진 이름을 알려 준다(비밀 값은 없다)
python3 -c 'import json,sys; json.dump([["/nsu-demo/REDIS_HOST","x"],["/nsu-demo/POSTGRES_HOST","y"],["/nsu-demo/SPRING_DATA_REDIS_PASSWORD","z"]], open(sys.argv[1],"w"))' "$TMP/params.json"
miss="$(NSU_REQUIRED_KEYS= LC_ALL=C NSU_ENV_FILE="$TMP/x/backend.env" NSU_AWS_CLI="$TMP/fake-aws" "$HERE/ec2/write-env.sh" 2>&1 >/dev/null || true)"
check "기본 목록: 포트원·JWT·가입 값이 없으면 거절" 1 "$(printf '%s' "$miss" | grep -c -E 'PORTONE_API_SECRET.*JWT_ACCESS_TOKEN_SECRET|JWT_ACCESS_TOKEN_SECRET.*PORTONE_API_SECRET' || true)"

echo "== Compose: backend가 값을 그대로 받음(format: raw)"
mkdir -p "$TMP/proj"
cp "$HERE/compose.yaml" "$TMP/proj/"
cp -R "$HERE/nginx" "$TMP/proj/nginx"
cp "$TMP/proj/nginx/access/team.conf" "$TMP/proj/nginx/access/current.conf"
mkdir -p "$TMP/proj/nginx/tls" "$TMP/proj/nginx/client-ca"
"$OPENSSL" req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 1 -subj /CN=demo.test \
  -keyout "$TMP/proj/nginx/tls/privkey.pem" -out "$TMP/proj/nginx/tls/fullchain.pem" 2>/dev/null
NSU_CA_DIR="$TMP/ca" NSU_CA_PASS="$("$OPENSSL" rand -hex 16)" OPENSSL="$OPENSSL" \
  "$HERE/ca/team-ca.sh" init >/dev/null 2>&1
cp "$TMP/ca/ca.crt" "$TMP/ca/crl.pem" "$TMP/proj/nginx/client-ca/"
chmod -R a+rX "$TMP/proj"
printf 'NSU_DEMO_DOMAIN=demo.test\n' > "$TMP/proj/.env"
# 시험에서만: 포트를 임의로, backend는 env를 출력하는 alpine으로 바꾼다
cat > "$TMP/proj/override.yaml" <<'YAML'
services:
  nginx:
    ports: !override
      - "127.0.0.1::443"
  backend:
    image: alpine
    restart: "no"
    command: ["printenv", "SPRING_DATA_REDIS_PASSWORD"]
YAML
dc() { (cd "$TMP/proj" && docker compose -p "$PROJ" -f compose.yaml -f override.yaml "$@"); }

chmod 644 "$ENVF"   # 시험 컨테이너 실행 사용자가 읽을 수 있게(서버에서는 root가 읽는다)
# 앞의 거절 시험으로 파일이 그대로이므로 처음 값이 들어 있다
check "컨테이너가 받은 값" "$SECRET" "$(NSU_ENV_FILE="$ENVF" dc run --rm --no-deps backend 2>/dev/null | tr -d '\r')"
check "컨테이너의 한글 값" "음악" "$(NSU_ENV_FILE="$ENVF" dc run --rm --no-deps backend printenv MUSIC_REGISTRY_DEMO_CLASSIFICATION 2>/dev/null | tr -d '\r')"
check "backend 문자 로캘 UTF-8(S5)" "C.UTF-8" "$(NSU_ENV_FILE="$ENVF" dc run --rm --no-deps backend printenv LC_ALL 2>/dev/null | tr -d '\r')"
check "nginx에는 비밀값 없음" 0 "$(NSU_ENV_FILE="$ENVF" dc config --format json | python3 -c 'import json,sys; print(int("SPRING_DATA_REDIS_PASSWORD" in json.load(sys.stdin)["services"]["nginx"].get("environment",{})))')"

echo "== Compose: backend 고정 값과 게시 범위(NSU-152)"
cfg="$(NSU_ENV_FILE="$ENVF" dc config --format json)"
jq_py() { printf '%s' "$cfg" | python3 -I -c "import json,sys; c=json.load(sys.stdin)['services']; $1"; }
check "환경 DEMO·프로필 demo(S1)" "DEMO,demo" "$(jq_py "e=c['backend']['environment']; print(e['APP_ENVIRONMENT']+','+e['SPRING_PROFILES_ACTIVE'])")"
check "API 문서 끔(N8)" false "$(jq_py "print(c['backend']['environment']['SPRINGDOC_API_DOCS_ENABLED'])")"
check "프록시 신뢰 framework(N2)" framework "$(jq_py "print(c['backend']['environment']['SERVER_FORWARD_HEADERS_STRATEGY'])")"
check "backend 8080은 127.0.0.1에만 게시" "127.0.0.1:8080" "$(jq_py "p=c['backend']['ports']; print(','.join(sorted(x['host_ip']+':'+str(x['published']) for x in p)))")"
check "금지 값을 compose에 두지 않음(S8·S11·L4·T42)" 0 "$(printf '%s' "$cfg" | grep -c -i -E 'SPRING_FLYWAY_(URL|USER)|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|LOG_(LEVEL|FILE)|LOGGING_|SPRING_APPLICATION_JSON|scheduling|notify-active|NOTIFY_ACTIVE' || true)"
check "nginx가 전달 헤더 파일을 받음" 1 "$(jq_py "print(int(any(v['target']=='/etc/nginx/forwarded-headers.conf' for v in c['nginx']['volumes'])))")"

echo "== 환경 파일이 없어도 nginx만 다시 만듦(초기화 4단계)"
export NSU_ENV_FILE="$TMP/없는/backend.env"
check "compose config 성공" 0 "$(dc config -q >/dev/null 2>&1; echo $?)"
check "nginx 다시 만들기 성공" 0 "$(dc up -d --no-deps --force-recreate nginx >/dev/null 2>&1; echo $?)"
for _ in $(seq 1 20); do
  [[ "$(dc ps --format '{{.State}}' nginx 2>/dev/null)" == running ]] && break; sleep 0.5
done
sleep 1
check "nginx 실행 중" running "$(dc ps --format '{{.State}}' nginx)"
check "nginx -t 통과" 0 "$(dc exec -T nginx nginx -t >/dev/null 2>&1; echo $?)"
unset NSU_ENV_FILE

echo
if (( fails > 0 )); then echo "실패 ${fails}건"; exit 1; fi
echo "모두 통과"
