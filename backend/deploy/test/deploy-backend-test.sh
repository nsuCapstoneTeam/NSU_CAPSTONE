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
  image)
    id="${FAKE_IMAGE_ID:-sha256:want}"
    # 첫 조회 뒤 태그가 다른 이미지로 바뀐 것을 흉내 낸다
    if [[ -n "${FAKE_RETAG_AFTER_FIRST:-}" && -e "$FAKE_DIR/.retag" ]]; then id=sha256:retagged; fi
    : > "$FAKE_DIR/.retag"
    echo "${FAKE_REVISION} $id" ;;
  inspect) if [[ -n "${FAKE_RETAG_AFTER_FIRST:-}" ]]; then echo sha256:retagged; else echo "${FAKE_RUNNING_IMAGE:-${FAKE_IMAGE_ID:-sha256:want}}"; fi ;;
  compose)
    if [[ "$*" == *" ps "* ]]; then echo fakecid; exit 0; fi
    [[ -z "${FAKE_COMPOSE_FAIL:-}" ]] || exit 1
    echo "compose-env: $(tr "\n" " " < "$FAKE_DIR/.env")shell-tag=${NSU_BACKEND_TAG:-}" >> "$FAKE_LOG" ;;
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
  printf 'NSU_DEMO_DOMAIN=demo.test\nNSU_BACKEND_TAG=sha-1111111\nNSU_BACKEND_LAST_GOOD_TAG=sha-1111111\n' > "$TMP/dir/.env"
  : > "$TMP/dir/compose.yaml"
  rm -f "$TMP/dir/.retag"
  unset FAKE_RETAG_AFTER_FIRST NSU_BACKEND_TAG FAKE_RUNNING_IMAGE FAKE_IMAGE_ID FAKE_CURL_DOWN FAKE_PULL_FAIL FAKE_COMPOSE_FAIL FAKE_HEALTH FAKE_DOCS FAKE_API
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
check "확인 통과 태그 갱신" "NSU_BACKEND_LAST_GOOD_TAG=sha-a812bc3" "$(grep '^NSU_BACKEND_LAST_GOOD_TAG=' "$TMP/dir/.env")"
check "직전 통과 태그 보관" "NSU_BACKEND_PREVIOUS_TAG=sha-1111111" "$(grep '^NSU_BACKEND_PREVIOUS_TAG=' "$TMP/dir/.env")"
check "다른 줄 보존" "NSU_DEMO_DOMAIN=demo.test" "$(grep '^NSU_DEMO_DOMAIN=' "$TMP/dir/.env")"
check "backend만 --force-recreate --no-deps" 1 "$(grep -c 'compose -f compose.yaml up -d --no-deps --force-recreate backend$' "$FAKE_LOG")"
check "다시 만들 때 .env가 이미 새 태그" 1 "$(grep -c 'compose-env: .*NSU_BACKEND_TAG=sha-a812bc3' "$FAKE_LOG")"
check "확인 기록 한 줄" 1 "$(grep -c "tag=sha-a812bc3 revision=$REV previous=sha-1111111 health=200 api-docs=404 api=401" "$TMP/dir/deploy.log")"
check ".env 임시 파일 없음" 0 "$(find "$TMP/dir" -name '.env.*' | wc -l | tr -d ' ')"

echo "== 셸에 다른 태그가 있어도 검증한 태그로 만든다(R1)"
reset; export NSU_BACKEND_TAG=sha-9999999
check "성공" 0 "$(ok sha-a812bc3)"
check "compose가 받은 태그" 1 "$(grep -c 'shell-tag=sha-a812bc3$' "$FAKE_LOG")"
check "셸 태그가 compose에 안 감" 0 "$(grep -c 'shell-tag=sha-9999999' "$FAKE_LOG" || true)"
reset; export FAKE_RUNNING_IMAGE=sha256:other
check "뜬 이미지가 검증한 이미지와 다르면 실패" 1 "$(ok sha-a812bc3)"
check "  기록 안 남김" 0 "$(test -f "$TMP/dir/deploy.log" && echo 1 || echo 0)"
check "  통과 태그 그대로" "NSU_BACKEND_LAST_GOOD_TAG=sha-1111111" "$(grep '^NSU_BACKEND_LAST_GOOD_TAG=' "$TMP/dir/.env")"

reset; export FAKE_RETAG_AFTER_FIRST=1
check "검증 뒤 태그가 바뀌면 실패(R1 재리뷰)" 1 "$(ok sha-a812bc3)"
check "  성공 기록 안 남김" 0 "$(test -f "$TMP/dir/deploy.log" && echo 1 || echo 0)"
check "  통과 태그 그대로" "NSU_BACKEND_LAST_GOOD_TAG=sha-1111111" "$(grep '^NSU_BACKEND_LAST_GOOD_TAG=' "$TMP/dir/.env")"

echo "== 연속 실패 뒤에도 안내는 마지막 통과 태그(R2)"
reset; export FAKE_HEALTH=503
check "B 실패" 1 "$(ok sha-bbbbbbb)"
export FAKE_REVISION=cccccccddddddddddddddddddddddddddddddddd
check "C 실패" 1 "$(ok sha-ccccccc)"
check "  안내가 실패한 B가 아닌 통과 태그 A" 1 "$(grep -c 'deploy-backend.sh sha-1111111' "$TMP/out" || true)"
check "  통과 태그 그대로 A" "NSU_BACKEND_LAST_GOOD_TAG=sha-1111111" "$(grep '^NSU_BACKEND_LAST_GOOD_TAG=' "$TMP/dir/.env")"
export FAKE_REVISION="$REV"

echo "== 롤백(같은 명령, 직전 태그)"
reset; ok sha-a812bc3 >/dev/null
export FAKE_REVISION=1111111bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb
check "롤백 성공" 0 "$(ok sha-1111111)"
check "태그가 직전으로" "NSU_BACKEND_TAG=sha-1111111" "$(tagline)"
check "직전 통과 태그가 방금 쓴 태그로" "NSU_BACKEND_PREVIOUS_TAG=sha-a812bc3" "$(grep '^NSU_BACKEND_PREVIOUS_TAG=' "$TMP/dir/.env")"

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

echo "== 롤백 경계(NSU_BACKEND_BOUNDARY_TAG)"
B=sha-a812bc3
reset; echo "NSU_BACKEND_BOUNDARY_TAG=$B" >> "$TMP/dir/.env"
check "경계 태그 첫 배포 성공" 0 "$(ok $B)"
check "  경계 이전 태그는 previous=없음" 1 "$(grep -c "tag=$B .* previous=없음 " "$TMP/dir/deploy.log")"
export FAKE_REVISION=bbbbbbbccccccccccccccccccccccccccccccccc
check "경계 이후 배포 성공" 0 "$(ok sha-bbbbbbb)"
check "  경계 태그는 되돌릴 곳으로 나옴" 1 "$(grep -c "tag=sha-bbbbbbb .* previous=$B " "$TMP/dir/deploy.log")"
export FAKE_REVISION="$REV"
check "경계 태그로 되돌리기" 0 "$(ok $B)"
check "  직전 통과 태그가 경계 이후면 previous=로 나옴" 1 "$(grep -c "tag=$B .* previous=sha-bbbbbbb " "$TMP/dir/deploy.log")"
# 경계 태그를 다시 배포하다 실패: 경계 이전 태그를 안내하지 않는다
reset; printf 'NSU_BACKEND_BOUNDARY_TAG=%s\nNSU_BACKEND_TAG=%s\nNSU_BACKEND_LAST_GOOD_TAG=%s\nNSU_BACKEND_PREVIOUS_TAG=sha-1111111\n' "$B" "$B" "$B" > "$TMP/dir/.env"
printf 'x tag=sha-1111111 revision=r previous=없음 health=200\nx tag=%s revision=r previous=sha-1111111 health=200\n' "$B" > "$TMP/dir/deploy.log"
export FAKE_HEALTH=503
check "경계 태그 재배포 실패" 1 "$(ok $B)"
check "  경계 이전 태그로 되돌리라고 안내하지 않음" 0 "$(grep -c 'deploy-backend.sh sha-1111111' "$TMP/out" || true)"
check "  앞으로 배포하라는 안내" 1 "$(grep -c '경계 이전' "$TMP/out")"
unset FAKE_HEALTH
reset
reset; printf 'NSU_BACKEND_BOUNDARY_TAG=%s\nNSU_BACKEND_TAG=%s\nNSU_BACKEND_LAST_GOOD_TAG=%s\nNSU_BACKEND_PREVIOUS_TAG=sha-1111111\n' "$B" "$B" "$B" > "$TMP/dir/.env"
printf 'x tag=sha-1111111 revision=r previous=없음 health=200\nx tag=%s revision=r previous=sha-1111111 health=200\n' "$B" > "$TMP/dir/deploy.log"
check "경계 재배포 성공" 0 "$(ok $B)"
check "  PREVIOUS가 경계 이전이면 previous=없음" 1 "$(grep -c "tag=$B .* previous=없음 " "$TMP/dir/deploy.log")"
reset
check "키가 없으면 지금처럼 직전 태그 안내" 1 "$(FAKE_HEALTH=503 ok sha-a812bc3 >/dev/null; grep -c 'deploy-backend.sh sha-1111111' "$TMP/out")"

# R1-1: 경계 태그가 뜬 뒤 health 실패 → 수정 태그로 전진. 경계 이전 태그로 되돌리라고 하지 않는다
reset; echo "NSU_BACKEND_BOUNDARY_TAG=$B" >> "$TMP/dir/.env"
printf 'x tag=sha-1111111 revision=r previous=없음 health=200\n' > "$TMP/dir/deploy.log"
export FAKE_HEALTH=503
check "경계 첫 배포 health 실패" 1 "$(ok $B)"
check "  경계 이전 태그로 되돌리라고 안내하지 않음" 0 "$(grep -c 'deploy-backend.sh sha-1111111' "$TMP/out" || true)"
unset FAKE_HEALTH
export FAKE_REVISION=bbbbbbbccccccccccccccccccccccccccccccccc
export FAKE_HEALTH=503
check "수정 태그도 실패" 1 "$(ok sha-bbbbbbb)"
check "  경계 이전 태그로 되돌리라고 안내하지 않음" 0 "$(grep -c 'deploy-backend.sh sha-1111111' "$TMP/out" || true)"
unset FAKE_HEALTH
check "수정 태그 성공" 0 "$(ok sha-bbbbbbb)"
check "  previous=없음" 1 "$(grep -c "tag=sha-bbbbbbb .* previous=없음 " "$TMP/dir/deploy.log")"
# R1-2: 경계 이전에 배포된 태그를 경계 뒤에 다시 배포해도 되돌릴 곳으로 내지 않는다
reset; printf 'NSU_BACKEND_BOUNDARY_TAG=%s\nNSU_BACKEND_TAG=sha-1111111\nNSU_BACKEND_LAST_GOOD_TAG=sha-1111111\nNSU_BACKEND_PREVIOUS_TAG=%s\n' "$B" "$B" > "$TMP/dir/.env"
printf 'x tag=sha-1111111 revision=r previous=없음 health=200\nx tag=%s revision=r previous=없음 health=200\nx tag=sha-1111111 revision=r previous=%s health=200\n' "$B" "$B" > "$TMP/dir/deploy.log"
export FAKE_HEALTH=503 FAKE_REVISION=bbbbbbbccccccccccccccccccccccccccccccccc
check "경계 이전 태그를 다시 배포한 뒤 다음 배포 실패" 1 "$(ok sha-bbbbbbb)"
check "  경계 이전 태그로 되돌리라고 안내하지 않음" 0 "$(grep -c 'deploy-backend.sh sha-1111111' "$TMP/out" || true)"
unset FAKE_HEALTH
# R2-1: 경계 태그의 첫 이미지 받기가 실패해 기록이 없는 채 수정 태그를 처음 배포: 경계 확인 불가라 후보를 숨긴다
reset; echo "NSU_BACKEND_BOUNDARY_TAG=$B" >> "$TMP/dir/.env"
export FAKE_PULL_FAIL=1
check "경계 첫 이미지 받기 실패" 1 "$(ok $B)"
unset FAKE_PULL_FAIL
export FAKE_HEALTH=503 FAKE_REVISION=bbbbbbbccccccccccccccccccccccccccccccccc
check "경계 기록 없이 수정 태그 실패" 1 "$(ok sha-bbbbbbb)"
check "  경계 이전 태그로 되돌리라고 안내하지 않음" 0 "$(grep -c 'deploy-backend.sh sha-1111111' "$TMP/out" || true)"
check "  확인할 수 없다는 안내" 1 "$(grep -c '확인할 수 없' "$TMP/out")"
unset FAKE_HEALTH
check "경계 기록 없이 수정 태그 성공" 0 "$(ok sha-bbbbbbb)"
check "  previous=없음" 1 "$(grep -c "tag=sha-bbbbbbb .* previous=없음 " "$TMP/dir/deploy.log")"
# R2-2: 로그 이력 없이 .env만 이어 쓰던 서버. 경계 시작 때 기존 통과 태그를 경계 이전으로 남겨, 뒤에 다시 배포해도 제외
reset; echo "NSU_BACKEND_BOUNDARY_TAG=$B" >> "$TMP/dir/.env"
check "로그 없이 경계 배포 성공" 0 "$(ok $B)"
export FAKE_REVISION=1111111bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb
check "경계 이전 태그를 직접 재배포" 0 "$(ok sha-1111111)"
export FAKE_HEALTH=503 FAKE_REVISION=bbbbbbbccccccccccccccccccccccccccccccccc
check "다음 배포 실패" 1 "$(ok sha-bbbbbbb)"
check "  경계 이전 태그로 되돌리라고 안내하지 않음" 0 "$(grep -c 'deploy-backend.sh sha-1111111' "$TMP/out" || true)"
unset FAKE_HEALTH
# 동엽 리뷰 1: 경계 키 줄의 값이 비었거나 형식이 틀리면 배포 전에 멈춘다
for bad in '' 'sha-<경계 태그>'; do
  reset; echo "NSU_BACKEND_BOUNDARY_TAG=$bad" >> "$TMP/dir/.env"
  check "경계 키 값이 [$bad]이면 배포를 멈춤" 1 "$(ok sha-a812bc3)"
  check "  형식 안내" 1 "$(grep -c 'NSU_BACKEND_BOUNDARY_TAG 값이' "$TMP/out")"
  check "  컨테이너 건드리지 않음" 0 "$(grep -c '^compose' "$FAKE_LOG" || true)"
  check "  .env 그대로" "NSU_BACKEND_TAG=sha-1111111" "$(tagline)"
done
# 동엽 리뷰 3: 경계를 뒤 태그로 옮김. 옛 경계 뒤에 통과한 태그도 새 경계 앞이면 되돌릴 곳으로 내지 않는다
reset; printf 'NSU_BACKEND_BOUNDARY_TAG=sha-bbbbbbb\nNSU_BACKEND_TAG=sha-1111111\nNSU_BACKEND_LAST_GOOD_TAG=sha-1111111\nNSU_BACKEND_PREVIOUS_TAG=%s\n' "$B" > "$TMP/dir/.env"
printf 'x boundary-start tag=%s (경계 배포 시작)\nx tag=%s revision=r previous=없음 health=200\nx tag=sha-1111111 revision=r previous=%s health=200\n' "$B" "$B" "$B" > "$TMP/dir/deploy.log"
export FAKE_HEALTH=503 FAKE_REVISION=bbbbbbbccccccccccccccccccccccccccccccccc
check "새 경계 태그 첫 배포 실패" 1 "$(ok sha-bbbbbbb)"
check "  옛 경계 뒤 태그로 되돌리라고 안내하지 않음" 0 "$(grep -c 'deploy-backend.sh sha-1111111' "$TMP/out" || true)"
check "  앞으로 배포하라는 안내" 1 "$(grep -c '경계 이전' "$TMP/out")"
unset FAKE_HEALTH
export FAKE_REVISION="$REV"

echo
if (( fails > 0 )); then echo "실패 ${fails}건"; exit 1; fi
echo "모두 통과"
