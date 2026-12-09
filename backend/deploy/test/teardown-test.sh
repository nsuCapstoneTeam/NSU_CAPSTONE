#!/usr/bin/env bash
# teardown.sh의 삭제 대상·순서 시험(NSU-151). 가짜 aws를 PATH에 두므로 실제 AWS를 부르지 않는다.
#   1) 도메인 A 레코드가 Elastic IP를 가리키면 아무것도 지우기 전에 멈춘다
#   2) 이미 삭제 중인 RDS·Valkey는 삭제를 다시 요청하지 않고 기다리기만 한다
#   3) all은 Project 태그가 없는 S3 버킷·IAM 정책을 지우지 않는다
#   4) all의 사전 조회(태그·버킷 목록·연결 정책·역할)가 실패하면 아무것도 지우지 않고 멈춘다
#   5) 삭제 중 정책 태그 조회가 실패하면 정책을 역할에서 떼기 전에 멈춘다
#   6) 역할이 없으면(NoSuchEntity) 건너뛰고 끝낸다
#
#   backend/deploy/test/teardown-test.sh
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
TEARDOWN="$HERE/aws/teardown.sh"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

# 환경 변수로 상태를 정한다: FAKE_DNS_HIT=1(A 레코드가 주소를 가리킴), FAKE_DELETING=1(RDS·Valkey 삭제 중),
# FAKE_FAIL=<list-policy-tags|list-buckets|list-attached-role-policies|get-role>(그 조회가 AccessDenied로 실패),
# FAKE_FAIL_NTH=<n>(list-policy-tags만 n번째 호출부터 실패: 사전 확인은 통과하고 삭제 중에 실패), FAKE_NOROLE=1(get-role이 NoSuchEntity),
# 나머지는 고정: 인스턴스 없음, Elastic IP 한 개(1.2.3.4), 버킷 nsu-demo-tagged(태그 있음)·nsu-demo-other(없음),
# 역할에 고객 관리형 정책 OwnedPolicy(태그 있음, 연결 0)·OtherPolicy(태그 없음)가 붙어 있다.
mkdir -p "$TMP/bin"
cat >"$TMP/bin/aws" <<'AWS'
#!/usr/bin/env bash
echo "$*" >>"$FAKE_LOG"
svc="$1"; sub="$2"
if [[ "${FAKE_FAIL:-}" == "$sub" ]]; then echo "An error occurred (AccessDenied) when calling the $sub operation" >&2; exit 254; fi
case "$sub" in
  get-caller-identity) [[ "$*" == *Account* ]] && echo 000000000000 || echo "arn:aws:iam::000000000000:user/test" ;;
  get-resources) printf 'arn:aws:ec2:r:0:instance/i-1\tarn:aws:s3:::nsu-demo-tagged\n' ;;
  describe-db-snapshots) ;;
  describe-instances) ;;
  describe-addresses)
    if [[ "$*" == *AllocationId* ]]; then echo eipalloc-1
    elif [[ "$*" == *PublicIp* ]]; then echo 1.2.3.4
    elif [[ "$*" == *AssociationId* ]]; then echo None; fi ;;
  list-hosted-zones) echo /hostedzone/Z1 ;;
  list-resource-record-sets) [[ -z "${FAKE_DNS_HIT:-}" ]] || echo app.example.com. ;;
  describe-db-instances) [[ -z "${FAKE_DELETING:-}" ]] && echo available || echo deleting ;;
  describe-replication-groups) [[ -z "${FAKE_DELETING:-}" ]] && echo available || echo deleting ;;
  list-buckets) echo "nsu-demo-tagged nsu-demo-other" ;;
  list-object-versions) echo 0 ;;
  get-role)
    if [[ -n "${FAKE_NOROLE:-}" ]]; then echo "An error occurred (NoSuchEntity) when calling the GetRole operation" >&2; exit 254; fi
    echo '{}' ;;
  list-attached-role-policies) echo "arn:aws:iam::000000000000:policy/OwnedPolicy arn:aws:iam::000000000000:policy/OtherPolicy" ;;
  list-policy-tags)
    if [[ -n "${FAKE_FAIL_NTH:-}" ]]; then
      n=$(( $(cat "$FAKE_LOG.tags" 2>/dev/null || echo 0) + 1 )); echo "$n" >"$FAKE_LOG.tags"
      if (( n >= FAKE_FAIL_NTH )); then echo "An error occurred (AccessDenied) when calling the ListPolicyTags operation" >&2; exit 254; fi
    fi
    [[ "$*" == *OwnedPolicy* ]] && echo 1 || echo 0 ;;
  get-policy) echo 0 ;;
esac
exit 0
AWS
chmod +x "$TMP/bin/aws"

fails=0
check() {
  if [[ "$2" == "$3" ]]; then echo "  통과  $1 ($3)"; else echo "  실패  $1 (기대 $2, 실제 $3)"; fails=$((fails + 1)); fi
}
calls() { grep -c -- "$1" "$TMP/log" || true; } # 가짜 aws가 받은 호출 수

run() { # run <compute|all> [환경 변수...] : 종료 코드는 rc, 출력은 $TMP/out
  local scope="$1"; shift
  : >"$TMP/log"
  set +e
  echo "nsu-demo $scope" | env PATH="$TMP/bin:$PATH" FAKE_LOG="$TMP/log" "$@" bash "$TEARDOWN" "$scope" >"$TMP/out" 2>&1
  rc=$?
  set -e
}

echo "== 도메인 A 레코드가 Elastic IP를 가리킴: 아무것도 지우지 않고 멈춘다"
run compute FAKE_DNS_HIT=1
check "종료 코드가 0이 아님" 1 "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"
check "안내 문구" 1 "$(grep -c '도메인 A 레코드가 Elastic IP(1.2.3.4)를 가리킵니다' "$TMP/out")"
check "인스턴스 삭제 호출 없음" 0 "$(calls terminate-instances)"
check "주소 반납 호출 없음" 0 "$(calls release-address)"
check "RDS 삭제 호출 없음" 0 "$(calls delete-db-instance)"

echo "== A 레코드 없음: 주소를 반납한다"
run compute
check "종료 코드" 0 "$rc"
check "주소 반납" 1 "$(calls release-address)"

echo "== RDS·Valkey가 이미 삭제 중: 삭제를 다시 요청하지 않고 기다린다"
run compute FAKE_DELETING=1
check "종료 코드" 0 "$rc"
check "RDS 수정 호출 없음" 0 "$(calls modify-db-instance)"
check "RDS 삭제 호출 없음" 0 "$(calls delete-db-instance)"
check "Valkey 삭제 호출 없음" 0 "$(calls delete-replication-group)"
check "RDS 대기" 1 "$(calls 'wait db-instance-deleted')"
check "Valkey 대기" 1 "$(calls 'wait replication-group-deleted')"

echo "== 삭제 중이 아님: 삭제를 요청한다"
run compute
check "RDS 삭제 호출" 1 "$(calls delete-db-instance)"
check "Valkey 삭제 호출" 1 "$(calls delete-replication-group)"

echo "== all: Project 태그가 없는 버킷·정책은 지우지 않는다"
run all
check "종료 코드" 0 "$rc"
check "태그 있는 버킷은 지움" 1 "$(calls 'delete-bucket --bucket nsu-demo-tagged')"
check "태그 없는 버킷은 지우지 않음" 0 "$(calls 'delete-bucket --bucket nsu-demo-other')"
check "태그 없는 버킷 안내" 1 "$(grep -c '지우지 않는 S3 버킷(Project 태그 없음): nsu-demo-other' "$TMP/out")"
check "태그 있는 정책은 지움" 1 "$(calls 'delete-policy --policy-arn arn:aws:iam::000000000000:policy/OwnedPolicy')"
check "태그 없는 정책은 지우지 않음" 0 "$(calls 'delete-policy --policy-arn arn:aws:iam::000000000000:policy/OtherPolicy')"
check "태그 없는 정책은 역할에서 뗌" 1 "$(calls 'detach-role-policy --role-name nsu-demo-ec2 --policy-arn arn:aws:iam::000000000000:policy/OtherPolicy')"
check "확인 목록에 정책 안내" 1 "$(grep -c '역할에서 떼기만 하는 IAM 정책(Project 태그 없음): OtherPolicy' "$TMP/out")"

for failing in list-policy-tags list-buckets list-attached-role-policies get-role; do
  echo "== all: $failing 조회가 실패하면 아무것도 지우지 않고 멈춘다"
  run all FAKE_FAIL=$failing
  check "종료 코드가 0이 아님" 1 "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"
  check "끝 문구 없음" 0 "$(grep -c 'all 끝' "$TMP/out")"
  for call in terminate-instances release-address delete-db-instance delete-replication-group delete-bucket detach-role-policy delete-policy delete-role; do
    check "$call 호출 없음" 0 "$(calls "$call")"
  done
done

echo "== all: 삭제 중 정책 태그 조회가 실패하면 정책을 역할에서 떼기 전에 멈춘다"
rm -f "$TMP/log.tags"
run all FAKE_FAIL_NTH=3
check "종료 코드가 0이 아님" 1 "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"
check "삭제 단계의 태그 조회까지 갔음" 1 "$(grep -c 'IAM 정책 태그 조회 실패: OwnedPolicy' "$TMP/out")"
check "정책 떼기 호출 없음" 0 "$(calls detach-role-policy)"
check "정책 삭제 호출 없음" 0 "$(calls delete-policy)"

echo "== all: 역할이 없으면(NoSuchEntity) 건너뛰고 끝낸다"
run all FAKE_NOROLE=1
check "종료 코드" 0 "$rc"
check "역할 삭제 호출 없음" 0 "$(calls delete-role)"

echo
if [[ $fails -eq 0 ]]; then echo "모두 통과"; else echo "실패 ${fails}건"; exit 1; fi
