#!/usr/bin/env bash
# backend 배포·롤백 (NSU-152). ADR 02 "health와 재시작 기준", ADR-006 §19(SHA 롤백), 배포 요구사항 N8.
# 이미지 태그 sha-<커밋>을 받아 backend만 다시 만들고, 뜬 뒤 확인 결과를 한 줄로 남긴다.
#
#   /opt/nsu-demo/bin/deploy-backend.sh sha-a812bc3      # 배포
#   /opt/nsu-demo/bin/deploy-backend.sh <직전 태그>       # 롤백(같은 명령, 태그만 다르다)
#   /opt/nsu-demo/bin/deploy-backend.sh                  # 같은 태그로 다시 만들기(환경 값이 바뀐 뒤)
#
# - 순서: 태그 형식 → 환경 파일 → pull → 이미지 라벨의 커밋 대조 → .env의 NSU_BACKEND_TAG 교체 → 다시 만들기
#         → /actuator/health 200 → /v3/api-docs 404(N8) → 로그인 없는 API 401.
# - pull·라벨 대조가 실패하면 .env도 컨테이너도 건드리지 않는다.
# - compose에는 검증한 태그를 NSU_BACKEND_TAG로 직접 준다(셸에 다른 값이 있어도 compose는 프로세스 환경을 .env보다 우선한다).
#   성공을 기록하기 전에 뜬 컨테이너의 이미지가 방금 검증한 이미지와 같은지 대조한다.
# - 확인을 끝까지 통과한 태그만 NSU_BACKEND_LAST_GOOD_TAG에 남긴다. 연속으로 실패해도 롤백 안내는 그 태그를 가리킨다.
# - NSU_BACKEND_BOUNDARY_TAG(.env, 운영자가 적음)가 있으면 그 태그보다 앞서 배포된 태그는 롤백 대상으로 내지 않는다(runbook 9-3·9-4).
# - health가 안 돼도 자동으로 되돌리지 않는다(ADR 02: DB·Redis 문제를 이미지 문제로 오인하지 않는다).
#   먼저 Redis·RDS를 확인하고, 둘 다 정상일 때만 출력된 직전 태그로 이 스크립트를 다시 부른다.
# - 확인 기록은 화면과 $NSU_DEPLOY_DIR/deploy.log에 남긴다. 비밀 값은 다루지 않는다.
#
# 환경 변수
#   NSU_DEPLOY_DIR      compose.yaml과 .env가 있는 폴더 (기본 /opt/nsu-demo)
#   NSU_ENV_FILE        backend 환경 파일 (기본 /run/nsu-demo/backend.env, compose와 같은 이름)
#   NSU_DOCKER, NSU_CURL  docker·curl 명령 (시험에서 바꾼다)
#   NSU_HEALTH_WAIT     health를 기다릴 초 (기본 120)
#   NSU_HEALTH_INTERVAL 확인 간격 초 (기본 3)
set -euo pipefail

DIR="${NSU_DEPLOY_DIR:-/opt/nsu-demo}"
ENV_FILE="${NSU_ENV_FILE:-/run/nsu-demo/backend.env}"
read -r -a DOCKER <<< "${NSU_DOCKER:-docker}"
read -r -a CURL <<< "${NSU_CURL:-curl}"
WAIT="${NSU_HEALTH_WAIT:-120}"
INTERVAL="${NSU_HEALTH_INTERVAL:-3}"
IMAGE="ghcr.io/nsucapstoneteam/nsu-capstone-backend"
BASE="http://127.0.0.1:8080"
# 로그인 없이 부르면 401(JSON)이어야 하는 경로. 앞단 없이 backend가 직접 응답한다.
API_PATH="/api/v1/me/music"
DOTENV="$DIR/.env"

die() { echo "실패: $*" >&2; exit 1; }
env_get() { [[ -f "$DOTENV" ]] && grep -m1 -E "^$1=" "$DOTENV" | cut -d= -f2- || true; }
code() { local out; out="$("${CURL[@]}" -s -o /dev/null -w '%{http_code}' --max-time 5 "$@" 2>/dev/null || true)"; echo "${out:-000}"; }

current="$(env_get NSU_BACKEND_TAG)"
tag="${1:-$current}"
[[ -n "$tag" ]] || die "태그가 없습니다. 인수로 sha-<커밋>을 주세요."
[[ "$tag" =~ ^sha-[0-9a-f]{7,40}$ ]] || die "태그 형식이 sha-<커밋 16진수 7~40자>가 아닙니다: $tag (latest는 쓰지 않습니다)"
# 경계 키 줄이 있는데 값이 비었거나 형식이 다르면 보호가 꺼진 채 배포하지 않는다(키가 없으면 걸러 내지 않는다).
if [[ -f "$DOTENV" ]] && grep -q -E '^NSU_BACKEND_BOUNDARY_TAG=' "$DOTENV"; then
  [[ "$(env_get NSU_BACKEND_BOUNDARY_TAG)" =~ ^sha-[0-9a-f]{7,40}$ ]] \
    || die "NSU_BACKEND_BOUNDARY_TAG 값이 sha-<커밋> 형식이 아닙니다: '$(env_get NSU_BACKEND_BOUNDARY_TAG)'. 아무것도 바꾸지 않았습니다(runbook 9-4)."
fi
[[ -f "$ENV_FILE" ]] || die "환경 파일이 없습니다: $ENV_FILE. 먼저 sudo /opt/nsu-demo/bin/write-env.sh를 실행하세요."
[[ -f "$DIR/compose.yaml" ]] || die "compose.yaml이 없습니다: $DIR"

echo "이미지를 받습니다: $IMAGE:$tag"
"${DOCKER[@]}" pull "$IMAGE:$tag" >/dev/null || die "이미지를 받지 못했습니다(태그 오타이거나 아직 push 전이거나 패키지가 비공개). 아무것도 바꾸지 않았습니다."

# 태그 sha-<커밋>이 이미지에 찍힌 커밋과 같은지 본다(AC1). 커밋 라벨과 이미지 ID를 한 번의 inspect로 함께 읽어,
# 이후 태그가 바뀌어도 여기서 검증한 ID만 기준으로 삼는다.
inspected="$("${DOCKER[@]}" image inspect "$IMAGE:$tag" --format '{{index .Config.Labels "org.opencontainers.image.revision"}} {{.Id}}')"
revision="${inspected%% *}"
want_id="${inspected#* }"
[[ "$revision" =~ ^[0-9a-f]{40}$ && "$revision" == "${tag#sha-}"* ]] \
  || die "이미지 라벨의 커밋($revision)이 태그($tag)와 맞지 않습니다. 아무것도 바꾸지 않았습니다."

# .env는 지정한 키 줄만 바꾸고 나머지(NSU_DEMO_DOMAIN 등)는 그대로 둔다. 새 파일로 쓴 뒤 이름을 바꾼다.
tmp=""
trap 'rm -f "${tmp:-}"' EXIT
set_env() {
  local key
  tmp="$(mktemp "$DIR/.env.XXXXXX")"
  { [[ -f "$DOTENV" ]] && grep -v -E "^($(IFS='|'; echo "${*%%=*}"))=" "$DOTENV" || true; } > "$tmp"
  for key in "$@"; do echo "$key" >> "$tmp"; done
  chmod --reference="$DOTENV" "$tmp" 2>/dev/null || chmod 644 "$tmp"
  mv -f "$tmp" "$DOTENV"
  tmp=""
}

# 되돌릴 곳: 확인을 통과한 마지막 태그. 지금 태그와 같으면 그 앞의 통과 태그.
last_good="$(env_get NSU_BACKEND_LAST_GOOD_TAG)"
prev_good="$(env_get NSU_BACKEND_PREVIOUS_TAG)"
rollback_to="$last_good"
[[ "$last_good" == "$tag" ]] && rollback_to="$prev_good"

# 롤백 경계: 본문 해시에 선택 필드를 더한 배포(NSU-121·191·257)를 처음 올린 태그를 .env의 NSU_BACKEND_BOUNDARY_TAG에 적어 두면,
# 그보다 앞서 배포된 태그는 되돌릴 곳으로 내지 않는다(되돌리면 값이 조용히 사라진다). 서버에는 git이 없으므로 deploy.log의 기록 순서로 앞뒤를 가른다.
# 경계 태그를 처음 배포하려는 순간 deploy.log에 `boundary-start` 줄을 남겨, 그 배포가 health에서 실패해도 경계에 닿았음을 기억한다.
# 그 줄 앞에 지금의 통과 태그(LAST_GOOD·PREVIOUS)를 `boundary-pre` 줄로 남겨, 로그 이력이 없던 서버에서도 경계 이전 태그로 기억한다.
# 되돌릴 곳은 경계 첫 기록 줄 이후에만 나오고 그 앞에는 한 번도 나오지 않은 태그여야 한다(경계 이전 태그를 뒤에 다시 배포해도 제외).
# 경계가 설정됐는데 deploy.log에 없고 지금 배포하는 태그도 아니면(경계 첫 배포가 이미지 받기에서 실패한 뒤 수정 태그로 전진한 경우 등)
# 후보가 경계 이전인지 확인할 수 없으므로 후보를 내지 않는다. 키가 없으면 걸러 내지 않는다.
boundary="$(env_get NSU_BACKEND_BOUNDARY_TAG)"
boundary_blocked=""
log="$DIR/deploy.log"
if [[ -n "$boundary" ]]; then
  boundary_in_log() { [[ -f "$log" ]] && grep -q -F " tag=$boundary " "$log"; }
  if [[ "$tag" == "$boundary" ]] && ! boundary_in_log; then
    for pre in "$last_good" "$prev_good"; do
      [[ -n "$pre" && "$pre" != "$boundary" ]] && echo "$(date -u +%FT%TZ) boundary-pre tag=$pre (경계 이전 태그)" >> "$log"
    done
    echo "$(date -u +%FT%TZ) boundary-start tag=$tag (경계 배포 시작)" >> "$log"
  fi
  if ! boundary_in_log; then
    [[ -z "$rollback_to" ]] || { rollback_to=""; boundary_blocked=unknown; }
  elif [[ -n "$rollback_to" ]]; then
    # 후보가 경계 첫 줄 앞에 없고 뒤에 있으면 통과
    awk -v b=" tag=$boundary " -v c=" tag=$rollback_to " 'index($0,b){s=1} index($0,c){ if(s) after=1; else before=1 } END{exit !(after && !before)}' "$log" 2>/dev/null \
      || { rollback_to=""; boundary_blocked=before; }
  fi
fi
rollback_hint() {
  if [[ "$boundary_blocked" == before ]]; then echo "되돌릴 태그가 없습니다(경계 이전 태그($boundary 보다 앞)로는 되돌리지 않습니다. 고쳐서 앞으로 배포하세요)"
  elif [[ "$boundary_blocked" == unknown ]]; then echo "되돌릴 태그를 내지 않습니다(경계 태그 $boundary 가 deploy.log에 없어 후보가 경계 이전인지 확인할 수 없습니다. 고쳐서 앞으로 배포하세요)"
  else echo "$0 ${rollback_to:-<확인을 통과한 태그>}"; fi
}

set_env "NSU_BACKEND_TAG=$tag"
echo "backend를 다시 만듭니다: $tag"
if ! (cd "$DIR" && NSU_BACKEND_TAG="$tag" "${DOCKER[@]}" compose -f compose.yaml up -d --no-deps --force-recreate backend); then
  {
    echo "실패: backend를 다시 만들지 못했습니다. .env는 이미 ${tag}를 가리키고 컨테이너 상태는 알 수 없습니다."
    echo "  상태: docker compose -f $DIR/compose.yaml ps backend"
    echo "  원인을 본 뒤(환경 파일·이미지·메모리) 같은 명령을 다시 하거나, 되돌리려면: $(rollback_hint)"
  } >&2
  exit 1
fi

# 뜬 컨테이너가 검증한 이미지로 만들어졌는지 본다(셸 환경·.env의 다른 태그가 섞이지 않았는지).
cid="$(cd "$DIR" && NSU_BACKEND_TAG="$tag" "${DOCKER[@]}" compose -f compose.yaml ps -q backend)"
have_id=""
[[ -z "$cid" ]] || have_id="$("${DOCKER[@]}" inspect "$cid" --format '{{.Image}}')"
[[ -n "$want_id" && "$have_id" == "$want_id" ]] \
  || die "뜬 backend 컨테이너의 이미지($have_id)가 검증한 $tag 이미지($want_id)와 다릅니다. 셸에 NSU_BACKEND_TAG가 설정돼 있는지 확인하세요."

health=000
deadline=$((SECONDS + WAIT))
while :; do
  health="$(code "$BASE/actuator/health")"
  [[ "$health" == 200 || $SECONDS -ge $deadline ]] && break
  sleep "$INTERVAL"
done
if [[ "$health" != 200 ]]; then
  {
    echo "실패: ${WAIT}초 안에 /actuator/health가 200이 되지 않았습니다(마지막 $health). 자동으로 되돌리지 않았습니다."
    echo "  1) Redis(ElastiCache)와 RDS가 정상인지 먼저 봅니다(runbook ⑨). health는 DB·Redis를 포함해 그쪽 문제도 실패로 보입니다."
    echo "  2) 둘 다 정상이고 이번 이미지가 원인으로 보일 때만 되돌립니다: $(rollback_hint)"
    echo "  로그: docker compose -f $DIR/compose.yaml logs --tail 100 backend"
  } >&2
  exit 1
fi

docs="$(code "$BASE/v3/api-docs")"
[[ "$docs" == 404 ]] || die "/v3/api-docs가 404가 아닙니다($docs). SPRINGDOC_API_DOCS_ENABLED가 꺼져 있는지 확인하세요(N8)."
api="$(code "$BASE$API_PATH")"
[[ "$api" == 401 ]] || die "로그인 없는 $API_PATH 요청이 401이 아닙니다($api)."

line="$(date -u +%FT%TZ) tag=$tag revision=$revision previous=${rollback_to:-없음} health=$health api-docs=$docs api=$api"
# 확인을 끝까지 통과한 지금에서야 되돌릴 곳을 갱신한다.
if [[ "$last_good" != "$tag" ]]; then
  if [[ -n "$last_good" ]]; then
    set_env "NSU_BACKEND_PREVIOUS_TAG=$last_good" "NSU_BACKEND_LAST_GOOD_TAG=$tag"
  else
    set_env "NSU_BACKEND_LAST_GOOD_TAG=$tag"
  fi
fi
echo "$line" | tee -a "$DIR/deploy.log"
echo "확인 완료. 밖에서의 확인(nginx 경유·8080 차단)은 runbook ⑨를 따릅니다."
