#!/usr/bin/env bash
# 시연 AWS 리소스 지우기 (NSU-151). ADR 02 "데이터가 남는 곳과 환경 종료" 1번.
# 되돌릴 수 없다. 초기화 runbook(docs/runbook/demo_reset.md) 1~6단계를 마친 뒤에만 쓴다.
#
#   backend/deploy/aws/teardown.sh compute   EC2·Elastic IP·RDS·ElastiCache만 (요금이 드는 것, 크레딧 아끼기)
#   backend/deploy/aws/teardown.sh all       위에 더해 S3·Parameter Store·로그 그룹·IAM·네트워크까지
#
# compute: RDS는 마지막 스냅샷 없이 지우고 자동 백업도 지운다. 수동 스냅샷도 지운다. 다시 쓰려면
#          20-data.sh·40-ec2.sh로 새로 만든다(데이터는 없다).
# 두 모드 모두: 도메인 A 레코드가 Elastic IP를 가리키면 아무것도 지우기 전에 멈춘다(레코드를 먼저 지운다).
# all: Project 태그가 있는 S3 버킷과 태그가 있는 IAM 정책만 지운다. S3 버킷이 비어 있지 않으면 멈춘다. 객체 삭제는 초기화 runbook 3단계가 확인과 함께 한다.
# Route 53 호스팅 영역과 도메인, Identity Center 사용자, Budgets는 지우지 않는다(콘솔에서 따로).
set -euo pipefail
source "$(dirname "$0")/common.sh"

scope="${1:-}"
[[ "$scope" == compute || "$scope" == all ]] || { sed -n '2,13p' "$0"; exit 2; }
whoami_check

DB_ID="$PROJECT-db"
# 수동 스냅샷은 태그가 없다. 이 DB와 복구 시험 DB(-restore)의 것만 고르고, 확인 전에 목록을 보인다
snaps="$(aws rds describe-db-snapshots --snapshot-type manual \
  --query "DBSnapshots[?DBInstanceIdentifier=='$DB_ID' || DBInstanceIdentifier=='$DB_ID-restore'].DBSnapshotIdentifier" --output text)"

# 확인 목록과 삭제 대상은 같은 기준(Project 태그)이다. 이름 접두어만 같은 리소스는 지우지 않는다
tagged="$(aws resourcegroupstaggingapi get-resources --tag-filters "Key=Project,Values=$PROJECT" \
  --query 'ResourceTagMappingList[].ResourceARN' --output text | tr '\t' '\n' | sort)"
# 고객 관리형 정책은 Project 태그가 있을 때만 지운다(없으면 역할에서 떼기만 한다).
# 태그 조회가 실패하면 소유를 알 수 없으므로 멈춘다(실패를 "태그 있음"으로 읽지 않는다)
policy_owned() {
  local n
  n="$(aws iam list-policy-tags --policy-arn "$1" \
    --query "length(Tags[?Key=='Project' && Value=='$PROJECT'])" --output text)" || die "IAM 정책 태그 조회 실패: ${1##*/}"
  [[ "$n" =~ ^[0-9]+$ ]] || die "IAM 정책 태그 조회 결과를 읽을 수 없습니다: ${1##*/}: $n"
  (( n > 0 ))
}
ROLE="$PROJECT-ec2"
# 없다는 오류 코드(NoSuchEntity)만 "역할 없음"이다. 권한·통신 오류는 멈춘다(역할·정책을 남긴 채 성공으로 끝내지 않는다)
role_exists() {
  local out
  ! out="$(aws iam get-role --role-name "$ROLE" 2>&1)" || return 0
  [[ "$out" == *"(NoSuchEntity)"* ]] || die "IAM 역할 조회 실패: $out"
  return 1
}

echo "지울 리소스(계정 $(aws sts get-caller-identity --query Account --output text)):"
echo "$tagged"
echo "지울 RDS 수동 스냅샷: ${snaps:-없음}"
buckets=""
if [[ "$scope" == all ]]; then
  # 조회는 먼저 변수에 받는다: for 안의 명령 치환은 조회 실패를 삼켜 빈 목록으로 보이게 한다
  names="$(aws s3api list-buckets --query "Buckets[?starts_with(Name, '$PROJECT-')].Name" --output text)"
  for b in $names; do
    if grep -qxF "arn:aws:s3:::$b" <<<"$tagged"; then
      buckets+="$b "
    else
      echo "지우지 않는 S3 버킷(Project 태그 없음): $b"
    fi
  done
  echo "지울 S3 버킷: ${buckets:-없음}"
  if role_exists; then
    attached="$(aws iam list-attached-role-policies --role-name "$ROLE" --query 'AttachedPolicies[].PolicyArn' --output text)"
    for arn in $attached; do
      [[ "$arn" != arn:aws:iam::aws:policy/* ]] || continue
      if policy_owned "$arn"; then echo "지울 IAM 정책: ${arn##*/}"; else echo "역할에서 떼기만 하는 IAM 정책(Project 태그 없음): ${arn##*/}"; fi
    done
  fi
fi
echo
echo "되돌릴 수 없습니다. DB·Redis·업로드의 데이터가 모두 사라집니다."
read -r -p "지우려면 '$PROJECT $scope' 입력: " answer
[[ "$answer" == "$PROJECT $scope" ]] || die "취소했습니다"

# --- 반납할 Elastic IP를 도메인 A 레코드가 가리키면 멈춘다(주소가 다른 곳에 재할당되면 도메인이 남의 서버를 가리킨다).
# 아무것도 지우기 전에 확인한다. 레코드를 먼저 지우고(runbook ⑧) 다시 실행한다.
# 조회는 먼저 변수에 받는다: for 안의 명령 치환은 조회 실패를 삼켜 빈 목록으로 보이게 한다
allocs="$(aws ec2 describe-addresses --filters "Name=tag:Project,Values=$PROJECT" \
  --query 'Addresses[].AllocationId' --output text)"
zones="$(aws route53 list-hosted-zones --query 'HostedZones[].Id' --output text)"
for alloc in $allocs; do
  ip="$(aws ec2 describe-addresses --allocation-ids "$alloc" --query 'Addresses[0].PublicIp' --output text)"
  for z in $zones; do
    hit="$(aws route53 list-resource-record-sets --hosted-zone-id "$z" \
      --query "ResourceRecordSets[?Type=='A' && ResourceRecords[?Value=='$ip']].Name" --output text)"
    [[ -z "$hit" ]] || die "도메인 A 레코드가 Elastic IP($ip)를 가리킵니다: $hit. 레코드를 먼저 지우고 다시 실행하세요"
  done
done

# --- EC2와 Elastic IP
ids="$(aws ec2 describe-instances --filters "Name=tag:Project,Values=$PROJECT" \
  "Name=instance-state-name,Values=pending,running,stopping,stopped" \
  --query 'Reservations[].Instances[].InstanceId' --output text)"
if [[ -n "$ids" ]]; then
  aws ec2 terminate-instances --instance-ids $ids >/dev/null
  log "EC2 지우는 중: $ids"
fi
for alloc in $allocs; do
  assoc="$(nz "$(aws ec2 describe-addresses --allocation-ids "$alloc" --query 'Addresses[0].AssociationId' --output text)")"
  [[ -z "$assoc" ]] || aws ec2 disassociate-address --association-id "$assoc"
  aws ec2 release-address --allocation-id "$alloc"
  log "Elastic IP 반납: $alloc"
done

# --- RDS
had_db=0
# 없다는 오류 코드(DBInstanceNotFound, ReplicationGroupNotFound[Fault])만 "없음"이다. 권한·통신 오류는 멈춘다(지우지 않고 성공으로 끝내지 않는다)
if out="$(aws rds describe-db-instances --db-instance-identifier "$DB_ID" \
    --query 'DBInstances[0].DBInstanceStatus' --output text 2>&1)"; then
  had_db=1
  if [[ "$out" == deleting ]]; then
    log "RDS는 이미 지우는 중입니다: $DB_ID"
  else
    aws rds modify-db-instance --db-instance-identifier "$DB_ID" --no-deletion-protection --apply-immediately >/dev/null
    aws rds delete-db-instance --db-instance-identifier "$DB_ID" \
      --skip-final-snapshot --delete-automated-backups >/dev/null
    log "RDS 지우는 중: $DB_ID"
  fi
elif [[ "$out" != *"(DBInstanceNotFound)"* ]]; then
  die "RDS 조회 실패: $out"
fi
for snap in $snaps; do
  aws rds delete-db-snapshot --db-snapshot-identifier "$snap" >/dev/null
  log "RDS 수동 스냅샷 지움: $snap"
done

# --- ElastiCache (마지막 백업을 만들지 않는다)
CACHE_ID="$PROJECT-cache"
had_cache=0
if out="$(aws elasticache describe-replication-groups --replication-group-id "$CACHE_ID" \
    --query 'ReplicationGroups[0].Status' --output text 2>&1)"; then
  had_cache=1
  if [[ "$out" == deleting ]]; then
    log "ElastiCache는 이미 지우는 중입니다: $CACHE_ID"
  else
    aws elasticache delete-replication-group --replication-group-id "$CACHE_ID" >/dev/null
    log "ElastiCache 지우는 중: $CACHE_ID"
  fi
elif [[ "$out" != *"(ReplicationGroupNotFound"* ]]; then
  die "ElastiCache 조회 실패: $out"
fi

log "삭제가 끝나기를 기다립니다(RDS·ElastiCache는 10분 안팎)"
[[ -z "$ids" ]] || aws ec2 wait instance-terminated --instance-ids $ids
# 지운 것만 기다린다. 시간 초과 같은 실패는 여기서 멈춘다(성공으로 보고하지 않는다)
[[ "$had_db" == 0 ]] || aws rds wait db-instance-deleted --db-instance-identifier "$DB_ID"
[[ "$had_cache" == 0 ]] || aws elasticache wait replication-group-deleted --replication-group-id "$CACHE_ID"

if [[ "$scope" == compute ]]; then
  log "compute 끝. 남은 것: backend/deploy/aws/status.sh"
  exit 0
fi

# --- 파라미터·서브넷 그룹
aws rds delete-db-parameter-group --db-parameter-group-name "$PROJECT-pg" 2>/dev/null || true
aws rds delete-db-subnet-group --db-subnet-group-name "$PROJECT-db-subnets" 2>/dev/null || true
aws elasticache delete-cache-parameter-group --cache-parameter-group-name "$PROJECT-valkey" 2>/dev/null || true
aws elasticache delete-cache-subnet-group --cache-subnet-group-name "$PROJECT-cache-subnets" 2>/dev/null || true

# --- S3 (비어 있을 때만. 버전·삭제 표시까지 본다)
for b in $buckets; do
  left="$(aws s3api list-object-versions --bucket "$b" --max-items 1 \
    --query 'length([Versions[], DeleteMarkers[]][])' --output text 2>/dev/null || echo "?")"
  [[ "$left" == 0 || "$left" == None ]] || die "버킷이 비어 있지 않습니다: $b. 초기화 runbook 3단계부터 하세요"
  aws s3api delete-bucket --bucket "$b"
  log "버킷 지움: $b"
done

# --- Parameter Store
for prefix in "/$PROJECT" "/$PROJECT-admin"; do
  names="$(aws ssm get-parameters-by-path --path "$prefix" --query 'Parameters[].Name' --output text)"
  for name in $names; do
    aws ssm delete-parameter --name "$name"
    log "파라미터 지움: $name"
  done
done

# --- 로그 그룹
aws logs delete-log-group --log-group-name "/$PROJECT/ssh" 2>/dev/null && log "로그 그룹 지움: /$PROJECT/ssh" || true

# --- IAM
if role_exists; then
  aws iam remove-role-from-instance-profile --instance-profile-name "$ROLE" --role-name "$ROLE" 2>/dev/null || true
  aws iam delete-instance-profile --instance-profile-name "$ROLE" 2>/dev/null || true
  # 정책 이름을 가정하지 않는다. 콘솔에서 만든 역할은 관리형 정책을 연결해 쓰고, 남아 있으면 delete-role이 실패한다.
  for p in $(aws iam list-role-policies --role-name "$ROLE" --query 'PolicyNames' --output text); do
    aws iam delete-role-policy --role-name "$ROLE" --policy-name "$p"
  done
  attached="$(aws iam list-attached-role-policies --role-name "$ROLE" --query 'AttachedPolicies[].PolicyArn' --output text)"
  for arn in $attached; do
    # 태그는 떼기 전에 조회한다: 뗀 뒤 조회가 실패하면 정책이 역할에서 빠진 채 남아 재실행이 찾지 못한다
    owned=0
    [[ "$arn" == arn:aws:iam::aws:policy/* ]] || ! policy_owned "$arn" || owned=1
    aws iam detach-role-policy --role-name "$ROLE" --policy-arn "$arn"
    [[ "$arn" != arn:aws:iam::aws:policy/* ]] || continue # AWS 관리 정책은 떼기만 한다
    # Project 태그가 없는 정책은 소유를 알 수 없으므로 떼기만 한다(필요하면 콘솔에서 지운다)
    if [[ "$owned" == 0 ]]; then
      log "정책을 남깁니다(Project 태그 없음): ${arn##*/}"
      continue
    fi
    # 다른 곳에도 연결된 정책은 버전 이력까지 그대로 둔다
    if [[ "$(aws iam get-policy --policy-arn "$arn" --query Policy.AttachmentCount --output text)" != 0 ]]; then
      log "정책을 남깁니다(다른 곳에 연결됨): ${arn##*/}"
      continue
    fi
    for v in $(aws iam list-policy-versions --policy-arn "$arn" --query 'Versions[?!IsDefaultVersion].VersionId' --output text); do
      aws iam delete-policy-version --policy-arn "$arn" --version-id "$v"
    done
    aws iam delete-policy --policy-arn "$arn"
  done
  aws iam delete-role --role-name "$ROLE"
  log "역할 지움: $ROLE"
fi

# --- 네트워크 (보안 그룹 → 서브넷 → 경로표 → 인터넷 게이트웨이 → VPC)
VPC_ID="$(vpc_id)"
if [[ -n "$VPC_ID" ]]; then
  # DB·Redis 그룹이 EC2 그룹을 참조하므로 먼저 지운다
  for name in db cache ec2; do
    sg="$(sg_id "$name")"
    [[ -z "$sg" ]] || { aws ec2 delete-security-group --group-id "$sg"; log "보안 그룹 지움: $name"; }
  done
  for sn in $(aws ec2 describe-subnets --filters "Name=vpc-id,Values=$VPC_ID" --query 'Subnets[].SubnetId' --output text); do
    aws ec2 delete-subnet --subnet-id "$sn"
  done
  for rt in $(aws ec2 describe-route-tables --filters "Name=vpc-id,Values=$VPC_ID" "Name=tag:Project,Values=$PROJECT" \
      --query 'RouteTables[].RouteTableId' --output text); do
    aws ec2 delete-route-table --route-table-id "$rt"
  done
  for igw in $(aws ec2 describe-internet-gateways --filters "Name=attachment.vpc-id,Values=$VPC_ID" \
      --query 'InternetGateways[].InternetGatewayId' --output text); do
    aws ec2 detach-internet-gateway --internet-gateway-id "$igw" --vpc-id "$VPC_ID"
    aws ec2 delete-internet-gateway --internet-gateway-id "$igw"
  done
  aws ec2 delete-vpc --vpc-id "$VPC_ID"
  log "네트워크 지움: $VPC_ID"
fi

log "all 끝. 태그 편집기와 다음 날 Cost Explorer로 남은 것을 확인합니다(ADR 02 종료 순서 4번)"
