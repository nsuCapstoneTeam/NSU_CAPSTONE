#!/usr/bin/env bash
# status.sh의 ElastiCache 백업 조회 시험(NSU-151). 가짜 aws를 PATH에 두므로 실제 AWS를 부르지 않는다.
# 그룹 조회는 성공하고 백업 조회(describe-snapshots)만 실패해도 스크립트가 멈추는지,
# 그룹 조회가 실패하면 "(그룹 없음)"으로 가리지 않고 멈추는지 본다.
#
#   backend/deploy/test/status-test.sh
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
STATUS="$HERE/aws/status.sh"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

# FAKE_FAIL에 든 하위 명령만 실패시키고, 나머지는 빈 결과로 성공한다.
# describe-replication-groups는 표 조회(앞)와 이름 조회(33행, 쿼리에 "| [0]")를 구분해 실패시킬 수 있다:
# 표 조회는 성공하고 이름 조회만 실패하는 경우는 FAKE_FAIL=group-name
mkdir -p "$TMP/bin"
cat >"$TMP/bin/aws" <<'EOF'
#!/usr/bin/env bash
sub="$2"
echo "$*" >>"$FAKE_LOG"
[[ " ${FAKE_FAIL:-} " == *" $sub "* ]] && { echo "가짜 실패: $sub" >&2; exit 254; }
[[ "$sub" == describe-replication-groups && "$*" == *"| [0]"* && " ${FAKE_FAIL:-} " == *" group-name "* ]] \
  && { echo "가짜 실패: group-name" >&2; exit 254; }
case "$sub" in
  get-caller-identity) echo "arn:aws:iam::000000000000:user/test" ;;
  describe-replication-groups)
    # 그룹 이름 조회(--output text에 [0]) 때만 그룹이 있는 것처럼 답한다
    [[ "$*" == *"| [0]"* ]] && echo "nsu-demo-cache" ;;
  describe-snapshots) echo "nsu-demo-cache-snap" ;;
  list-buckets) echo "nsu-demo-bucket" ;;
  get-bucket-versioning) echo "None" ;;
esac
exit 0
EOF
chmod +x "$TMP/bin/aws"

fails=0
check() {
  if [[ "$2" == "$3" ]]; then echo "  통과  $1 ($3)"; else echo "  실패  $1 (기대 $2, 실제 $3)"; fails=$((fails + 1)); fi
}

run() { # run <FAKE_FAIL> : 종료 코드는 rc, 출력은 $TMP/out
  : >"$TMP/log"
  set +e
  PATH="$TMP/bin:$PATH" FAKE_LOG="$TMP/log" FAKE_FAIL="$1" bash "$STATUS" >"$TMP/out" 2>&1
  rc=$?
  set -e
}

echo "== 모두 성공: 백업을 그대로 보여 준다"
run ""
check "종료 코드" 0 "$rc"
check "백업 이름이 보임" 1 "$(grep -c '백업(비어 있어야 D1): nsu-demo-cache-snap' "$TMP/out")"

echo "== 두 번째 조회(describe-snapshots)만 실패: 멈춘다"
run "describe-snapshots"
check "종료 코드가 0이 아님" 1 "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"
check "백업 줄을 찍지 않음" 0 "$(grep -c '백업(비어 있어야 D1)' "$TMP/out")"

echo "== 표 조회는 성공하고 그룹 이름 조회만 실패: '(그룹 없음)'으로 가리지 않고 멈춘다"
run "group-name"
check "종료 코드가 0이 아님" 1 "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"
check "(그룹 없음)이 나오지 않음" 0 "$(grep -c '(그룹 없음)' "$TMP/out")"

echo "== S3 버킷 목록 조회 실패: 빈 목록으로 보지 않고 멈춘다"
run "list-buckets"
check "종료 코드가 0이 아님" 1 "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"

echo "== S3 버전 관리 조회 실패: 빈 상태로 보지 않고 멈춘다"
run "get-bucket-versioning"
check "종료 코드가 0이 아님" 1 "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"
check "버전 관리 줄을 찍지 않음" 0 "$(grep -c 'nsu-demo-bucket:' "$TMP/out")"

echo
if [[ $fails -eq 0 ]]; then echo "모두 통과"; else echo "실패 ${fails}건"; exit 1; fi
