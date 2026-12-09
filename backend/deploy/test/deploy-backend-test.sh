#!/usr/bin/env bash
# ec2/deploy-backend.sh의 로컬 시험(NSU-152). 가짜 docker·curl로 순서와 실패 때의 상태를 확인한다. AWS·실제 이미지는 쓰지 않는다.
#
#   backend/deploy/test/deploy-backend-test.sh
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fails=0
check() {
  if [[ "$2" == "$3" ]]; then echo "  통과  $1"; else echo "  실패  $1 (기대 [$2], 실제 [$3])"; fails=$((fails + 1)); fi
}

REV=a812bc3aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa   # 40자
cat > "$TMP/fake-docker" <<'SH'
#!/usr/bin/env bash
echo "$*" >> "$FAKE_LOG"
case "$1" in
  pull) [[ -z "${FAKE_PULL_FAIL:-}" ]] || exit 1 ;;
  image) echo "${FAKE_REVISION}" ;;
  compose) [[ -z "${FAKE_COMPOSE_FAIL:-}" ]] || exit 1; echo "compose-env: $(tr "\n" " " < "$FAKE_DIR/.env")" >> "$FAKE_LOG" ;;
esac
SH
cat > "$TMP/fake-curl" <<'SH'
#!/usr/bin/env bash
url="${@: -1}"
case "$url" in
  */actuator/health) [[ -z "${FAKE_CURL_DOWN:-}" ]] || { echo -n 000; exit 7; }; echo -n "${FAKE_HEALTH:-200}" ;;
  */v3/api-docs) echo -n "${FAKE_DOCS:-404}" ;;
  *) echo -n "${FAKE_API:-401}" ;;
esac
SH
chmod +x "$TMP/fake-docker" "$TMP/fake-curl"

export FAKE_LOG="$TMP/docker.log" FAKE_DIR="$TMP/dir" FAKE_REVISION="$REV"
mkdir -p "$TMP/dir"
touch "$TMP/backend.env"
reset() {
  : > "$FAKE_LOG"
  rm -f "$TMP/dir/deploy.log"
  printf 'NSU_DEMO_DOMAIN=demo.test\nNSU_BACKEND_TAG=sha-1111111\n' > "$TMP/dir/.env"
  : > "$TMP/dir/compose.yaml"
  unset FAKE_CURL_DOWN FAKE_PULL_FAIL FAKE_COMPOSE_FAIL FAKE_HEALTH FAKE_DOCS FAKE_API
  export FAKE_REVISION="$REV"
}
run() {
  NSU_DEPLOY_DIR="$TMP/dir" NSU_ENV_FILE="$TMP/backend.env" NSU_DOCKER="$TMP/fake-docker" NSU_CURL="$TMP/fake-curl" \
    NSU_HEALTH_WAIT=1 NSU_HEALTH_INTERVAL=1 "$HERE/ec2/deploy-backend.sh" "$@"
}
ok()   { if run "$@" >"$TMP/out" 2>&1; then echo 0; else echo 1; fi; }
tagline() { grep -m1 '^NSU_BACKEND_TAG=' "$TMP/dir/.env" || true; }

echo "== 성공"
reset
check "성공 종료" 0 "$(ok sha-a812bc3)"
check "태그 교체" "NSU_BACKEND_TAG=sha-a812bc3" "$(tagline)"
check "직전 태그 보관" "NSU_BACKEND_PREVIOUS_TAG=sha-1111111" "$(grep '^NSU_BACKEND_PREVIOUS_TAG=' "$TMP/dir/.env")"
check "다른 줄 보존" "NSU_DEMO_DOMAIN=demo.test" "$(grep '^NSU_DEMO_DOMAIN=' "$TMP/dir/.env")"
check "backend만 --force-recreate --no-deps" 1 "$(grep -c 'compose -f compose.yaml up -d --no-deps --force-recreate backend$' "$FAKE_LOG")"
check "다시 만들 때 .env가 이미 새 태그" 1 "$(grep -c 'compose-env: .*NSU_BACKEND_TAG=sha-a812bc3' "$FAKE_LOG")"
check "확인 기록 한 줄" 1 "$(grep -c "tag=sha-a812bc3 revision=$REV previous=sha-1111111 health=200 api-docs=404 api=401" "$TMP/dir/deploy.log")"
check ".env 임시 파일 없음" 0 "$(find "$TMP/dir" -name '.env.*' | wc -l | tr -d ' ')"

echo "== 롤백(같은 명령, 직전 태그)"
export FAKE_REVISION=1111111bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb
check "롤백 성공" 0 "$(ok sha-1111111)"
check "태그가 직전으로" "NSU_BACKEND_TAG=sha-1111111" "$(tagline)"
check "직전 태그가 방금 쓴 태그로" "NSU_BACKEND_PREVIOUS_TAG=sha-a812bc3" "$(grep '^NSU_BACKEND_PREVIOUS_TAG=' "$TMP/dir/.env")"

echo "== 인수 없음: 현재 태그로 다시 만들기"
reset
export FAKE_REVISION=1111111bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb
check "성공" 0 "$(ok)"
check "태그 그대로" "NSU_BACKEND_TAG=sha-1111111" "$(tagline)"
check "다시 만듦" 1 "$(grep -c 'force-recreate backend' "$FAKE_LOG")"

echo "== 거절: 아무것도 바꾸지 않음"
for bad in latest sha-xyz sha-12345 'sha-a812bc3;x'; do
  reset
  check "잘못된 태그 거절 [$bad]" 1 "$(ok "$bad")"
  check "  .env 그대로" "NSU_BACKEND_TAG=sha-1111111" "$(tagline)"
done
reset; export FAKE_PULL_FAIL=1
check "pull 실패 시 실패" 1 "$(ok sha-a812bc3)"
check "  .env 그대로" "NSU_BACKEND_TAG=sha-1111111" "$(tagline)"
check "  컨테이너 건드리지 않음" 0 "$(grep -c '^compose' "$FAKE_LOG" || true)"
reset; export FAKE_REVISION=ffffffffffffffffffffffffffffffffffffffff
check "라벨 불일치 시 실패" 1 "$(ok sha-a812bc3)"
check "  .env 그대로" "NSU_BACKEND_TAG=sha-1111111" "$(tagline)"
check "  컨테이너 건드리지 않음" 0 "$(grep -c '^compose' "$FAKE_LOG" || true)"
reset; export FAKE_REVISION=
check "라벨 없는 이미지 거절" 1 "$(ok sha-a812bc3)"
reset; rm "$TMP/backend.env"
check "환경 파일 없으면 실패" 1 "$(ok sha-a812bc3)"
check "  컨테이너 건드리지 않음" 0 "$(grep -c '^compose' "$FAKE_LOG" || true)"
touch "$TMP/backend.env"

echo "== 확인 실패"
reset; export FAKE_HEALTH=503
check "health 안 되면 실패" 1 "$(ok sha-a812bc3)"
check "  자동 롤백 없음(태그 유지)" "NSU_BACKEND_TAG=sha-a812bc3" "$(tagline)"
check "  다시 만들기는 한 번뿐" 1 "$(grep -c 'force-recreate backend' "$FAKE_LOG")"
check "  Redis·RDS 먼저 보라는 안내와 직전 태그" 1 "$(grep -c 'Redis.*RDS.*먼저' "$TMP/out")"
check "  안내에 직전 태그" 1 "$(grep -c 'sha-1111111' "$TMP/out")"
check "  확인 기록 안 남김" 0 "$(test -f "$TMP/dir/deploy.log" && echo 1 || echo 0)"
reset; export FAKE_DOCS=200
check "/v3/api-docs가 200이면 실패(N8)" 1 "$(ok sha-a812bc3)"
check "  기록 안 남김" 0 "$(test -f "$TMP/dir/deploy.log" && echo 1 || echo 0)"
reset; export FAKE_API=200
check "로그인 없는 API가 401이 아니면 실패" 1 "$(ok sha-a812bc3)"

reset; export FAKE_CURL_DOWN=1
check "curl이 연결 실패(000, exit 7)여도 health 실패로 끝남" 1 "$(ok sha-a812bc3)"
check "  마지막 코드가 000 하나로 보임" 1 "$(grep -c '마지막 000)' "$TMP/out")"
reset; export FAKE_COMPOSE_FAIL=1
check "compose 실패 시 실패" 1 "$(ok sha-a812bc3)"
check "  직전 태그 되돌리기 안내" 1 "$(grep -c 'sha-1111111' "$TMP/out")"
check "  확인 기록 안 남김" 0 "$(test -f "$TMP/dir/deploy.log" && echo 1 || echo 0)"

echo
if (( fails > 0 )); then echo "실패 ${fails}건"; exit 1; fi
echo "모두 통과"
