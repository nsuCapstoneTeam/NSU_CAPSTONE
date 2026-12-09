#!/usr/bin/env bash
# 시연 AWS 리소스 조회 (NSU-151). 읽기만 한다. 비밀값은 이름만 보이고 값은 읽지 않는다.
#
#   backend/deploy/aws/status.sh
set -euo pipefail
source "$(dirname "$0")/common.sh"
whoami_check

section() { echo; echo "== $1"; }

section "Project=$PROJECT 태그가 달린 리소스(태그 편집기와 같은 목록)"
aws resourcegroupstaggingapi get-resources --tag-filters "Key=Project,Values=$PROJECT" \
  --query 'ResourceTagMappingList[].ResourceARN' --output text | tr '\t' '\n' | sort

section "보안 그룹 들어오는 규칙"
aws ec2 describe-security-groups --filters "Name=tag:Project,Values=$PROJECT" --output text \
  --query 'SecurityGroups[].[GroupName, IpPermissions[].[FromPort, IpRanges[].CidrIp | join(`,`, @), UserIdGroupPairs[].GroupId | join(`,`, @)]]'

section "EC2"
aws ec2 describe-instances --filters "Name=tag:Project,Values=$PROJECT" --output table \
  --query 'Reservations[].Instances[].{id:InstanceId,state:State.Name,type:InstanceType,az:Placement.AvailabilityZone,ip:PublicIpAddress,imdsv2:MetadataOptions.HttpTokens,hop:MetadataOptions.HttpPutResponseHopLimit}'

section "RDS"
aws rds describe-db-instances --output table \
  --query "DBInstances[?starts_with(DBInstanceIdentifier, '$PROJECT')].{id:DBInstanceIdentifier,state:DBInstanceStatus,ver:EngineVersion,cls:DBInstanceClass,public:PubliclyAccessible,backup:BackupRetentionPeriod,protect:DeletionProtection}"
aws rds describe-db-snapshots --snapshot-type manual --output table \
  --query "DBSnapshots[?starts_with(DBInstanceIdentifier, '$PROJECT')].{snapshot:DBSnapshotIdentifier,created:SnapshotCreateTime}"

section "ElastiCache"
aws elasticache describe-replication-groups --output table \
  --query "ReplicationGroups[?starts_with(ReplicationGroupId, '$PROJECT')].{id:ReplicationGroupId,state:Status,node:CacheNodeType,tls:TransitEncryptionEnabled,auth:AuthTokenEnabled,snapshots:SnapshotRetentionLimit}"
# 조회 실패(권한·통신)를 "없음"으로 보이게 하지 않는다. 그룹이 없을 때는 조회하지 않고, 있으면 실패 시 멈춘다
cache_group="$(aws elasticache describe-replication-groups \
  --query "ReplicationGroups[?ReplicationGroupId=='$PROJECT-cache'].ReplicationGroupId | [0]" --output text)"
if [[ -z "$(nz "$cache_group")" ]]; then
  cache_snaps="(그룹 없음)"
else
  cache_snaps="$(aws elasticache describe-snapshots --replication-group-id "$PROJECT-cache" \
    --query 'Snapshots[].SnapshotName' --output text)"
fi
echo "백업(비어 있어야 D1): ${cache_snaps:-없음}"

section "Parameter Store (이름과 종류만)"
for prefix in "/$PROJECT" "/$PROJECT-admin"; do
  aws ssm describe-parameters --parameter-filters "Key=Path,Option=OneLevel,Values=$prefix" \
    --query 'Parameters[].[Name,Type]' --output text
done

section "S3 버킷 버전 관리(비어 있어야 D2)"
# 조회 실패(권한·통신)가 "버킷 없음"·"버전 관리 비어 있음"으로 보이지 않게 결과를 먼저 받는다
buckets="$(aws s3api list-buckets --query "Buckets[?starts_with(Name, '$PROJECT-')].Name" --output text)"
for b in $buckets; do
  versioning="$(aws s3api get-bucket-versioning --bucket "$b" --query Status --output text)"
  echo "$b: $versioning"
done
