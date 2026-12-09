#!/usr/bin/env bash
# ④ RDS PostgreSQL과 ElastiCache Valkey (NSU-151). 요금이 든다(ADR 02 "비용과 예산").
# ADR 02 "서비스 배치"·"Redis: ElastiCache와 ADR 01", 배포 요구사항 L1·D1·D3·D5.
#
#   backend/deploy/aws/20-data.sh db       RDS만
#   backend/deploy/aws/20-data.sh cache    ElastiCache만
#   backend/deploy/aws/20-data.sh all      둘 다
#
# 비밀값은 스크립트가 무작위로 만들어 Parameter Store에 넣고, 명령 인수·화면에 내지 않는다.
#   /nsu-demo-admin/DB_MASTER_PASSWORD     RDS 관리자. 인스턴스 역할이 읽는 /nsu-demo/ 밖에 둔다
#   /nsu-demo/SPRING_DATA_REDIS_PASSWORD   ElastiCache AUTH 토큰
# 앱용 DB 계정과 그 비밀번호(/nsu-demo/SPRING_DATASOURCE_PASSWORD)는 runbook에서 psql로 만든다.
#
# 환경 변수
#   NSU_PG_VERSION      기본 18.7 (ADR 02)
#   NSU_PG_BACKUP_DAYS  RDS 자동 백업 보존 일수. 기본 1. AWS Free 플랜은 7일을 거부한다(2026-12-09 실제 계정).
#                       유료 플랜이면 ADR 02의 7을 준다
set -euo pipefail
source "$(dirname "$0")/common.sh"

PG_VERSION="${NSU_PG_VERSION:-18.7}"
PG_BACKUP_DAYS="${NSU_PG_BACKUP_DAYS:-1}"
DB_ID="$PROJECT-db"
CACHE_ID="$PROJECT-cache"

# 이미 있는 RDS도 준비될 때까지 기다린 뒤 접속 주소를 Parameter에 채운다(만든 뒤 저장 전에 멈춘 경우)
publish_db() {
  aws rds wait db-instance-available --db-instance-identifier "$DB_ID"
  local host
  host="$(aws rds describe-db-instances --db-instance-identifier "$DB_ID" \
    --query 'DBInstances[0].Endpoint.Address' --output text)"
  ssm_put_plain /nsu-demo/POSTGRES_HOST "$host"
  ssm_put_plain /nsu-demo/POSTGRES_PORT 5432
  ssm_put_plain /nsu-demo/POSTGRES_DB capstone_db
  log "RDS 준비됨: $host"
}

create_db() {
  if aws rds describe-db-instances --db-instance-identifier "$DB_ID" >/dev/null 2>&1; then
    log "RDS 있음: $DB_ID"
    publish_db
    return 0
  fi
  local family
  family="$(nz "$(aws rds describe-db-engine-versions --engine postgres --engine-version "$PG_VERSION" \
    --query 'DBEngineVersions[0].DBParameterGroupFamily' --output text)")"
  [[ -n "$family" ]] || die "PostgreSQL ${PG_VERSION}을 이 리전에서 쓸 수 없습니다(NSU_PG_VERSION 확인)"

  confirm "RDS PostgreSQL $PG_VERSION db.t4g.micro, gp3 20GiB, Single-AZ($NSU_AZ)를 만듭니다. 월 약 \$21(ADR 02)."

  # L1: 오류 로그에 값이 남지 않게 한다
  if ! aws rds describe-db-parameter-groups --db-parameter-group-name "$PROJECT-pg" >/dev/null 2>&1; then
    aws rds create-db-parameter-group --db-parameter-group-name "$PROJECT-pg" \
      --db-parameter-group-family "$family" --description "nsu-demo L1" \
      --tags $(tags_kv "$PROJECT-pg") >/dev/null
  fi
  aws rds modify-db-parameter-group --db-parameter-group-name "$PROJECT-pg" --parameters \
    'ParameterName=log_error_verbosity,ParameterValue=terse,ApplyMethod=immediate' \
    'ParameterName=log_statement,ParameterValue=none,ApplyMethod=immediate' \
    'ParameterName=log_min_duration_statement,ParameterValue=-1,ApplyMethod=immediate' >/dev/null
  log "파라미터 그룹: $PROJECT-pg ($family)"

  if ! aws rds describe-db-subnet-groups --db-subnet-group-name "$PROJECT-db-subnets" >/dev/null 2>&1; then
    aws rds create-db-subnet-group --db-subnet-group-name "$PROJECT-db-subnets" \
      --db-subnet-group-description "nsu-demo private" \
      --subnet-ids "$(subnet_id private-a)" "$(subnet_id private-c)" \
      --tags $(tags_kv "$PROJECT-db-subnets") >/dev/null
  fi

  local pw
  pw="$(secret_file)"
  random_secret_to "$pw"
  ssm_put /nsu-demo-admin/DB_MASTER_PASSWORD SecureString "$pw"
  # 이미 있던 값을 쓴다(다시 실행했을 때 새 값과 어긋나지 않게)
  aws ssm get-parameter --name /nsu-demo-admin/DB_MASTER_PASSWORD --with-decryption \
    --query Parameter.Value --output text | tr -d '\n' > "$pw"

  aws rds create-db-instance \
    --db-instance-identifier "$DB_ID" \
    --engine postgres --engine-version "$PG_VERSION" \
    --db-instance-class db.t4g.micro \
    --storage-type gp3 --allocated-storage 20 --storage-encrypted \
    --master-username nsu_admin --master-user-password "file://$pw" \
    --db-name capstone_db \
    --db-subnet-group-name "$PROJECT-db-subnets" \
    --vpc-security-group-ids "$(sg_id db)" \
    --no-publicly-accessible --no-multi-az --availability-zone "$NSU_AZ" \
    --db-parameter-group-name "$PROJECT-pg" \
    --backup-retention-period "$PG_BACKUP_DAYS" \
    --preferred-backup-window 17:00-17:30 \
    --preferred-maintenance-window wed:18:00-wed:18:30 \
    --no-auto-minor-version-upgrade \
    --deletion-protection \
    --copy-tags-to-snapshot \
    --tags $(tags_kv "$DB_ID") >/dev/null
  log "RDS 만드는 중(10분 안팎). 기다립니다"
  publish_db
}

publish_cache() {
  aws elasticache wait replication-group-available --replication-group-id "$CACHE_ID"
  local host
  host="$(aws elasticache describe-replication-groups --replication-group-id "$CACHE_ID" \
    --query 'ReplicationGroups[0].NodeGroups[0].PrimaryEndpoint.Address' --output text)"
  ssm_put_plain /nsu-demo/REDIS_HOST "$host"
  ssm_put_plain /nsu-demo/REDIS_PORT 6379
  ssm_put_plain /nsu-demo/SPRING_DATA_REDIS_SSL_ENABLED true
  log "ElastiCache 준비됨: $host"
}

create_cache() {
  if aws elasticache describe-replication-groups --replication-group-id "$CACHE_ID" >/dev/null 2>&1; then
    log "ElastiCache 있음: $CACHE_ID"
    publish_cache
    return 0
  fi
  local version family
  read -r version family < <(aws elasticache describe-cache-engine-versions --engine valkey --default-only \
    --query 'CacheEngineVersions[0].[EngineVersion,CacheParameterGroupFamily]' --output text)
  [[ -n "$(nz "$family")" ]] || die "Valkey 기본 버전을 찾지 못했습니다"

  confirm "ElastiCache Valkey $version cache.t4g.micro 노드 1개($NSU_AZ), TLS+AUTH, 백업 없음을 만듭니다. 월 약 \$14(ADR 02)."

  # D1: noeviction, 데이터 메모리 약 256MiB(512MiB의 50%, 미검증 → INFO memory로 확인)
  if ! aws elasticache describe-cache-parameter-groups --cache-parameter-group-name "$PROJECT-valkey" >/dev/null 2>&1; then
    aws elasticache create-cache-parameter-group --cache-parameter-group-name "$PROJECT-valkey" \
      --cache-parameter-group-family "$family" --description "nsu-demo D1" \
      --tags $(tags_kv "$PROJECT-valkey") >/dev/null
  fi
  aws elasticache modify-cache-parameter-group --cache-parameter-group-name "$PROJECT-valkey" \
    --parameter-name-values \
    'ParameterName=maxmemory-policy,ParameterValue=noeviction' \
    'ParameterName=reserved-memory-percent,ParameterValue=50' >/dev/null
  log "파라미터 그룹: $PROJECT-valkey ($family)"

  if ! aws elasticache describe-cache-subnet-groups --cache-subnet-group-name "$PROJECT-cache-subnets" >/dev/null 2>&1; then
    aws elasticache create-cache-subnet-group --cache-subnet-group-name "$PROJECT-cache-subnets" \
      --cache-subnet-group-description "nsu-demo private" \
      --subnet-ids "$(subnet_id private-a)" "$(subnet_id private-c)" \
      --tags $(tags_kv "$PROJECT-cache-subnets") >/dev/null
  fi

  local token
  token="$(secret_file)"
  random_secret_to "$token"
  ssm_put /nsu-demo/SPRING_DATA_REDIS_PASSWORD SecureString "$token"
  aws ssm get-parameter --name /nsu-demo/SPRING_DATA_REDIS_PASSWORD --with-decryption \
    --query Parameter.Value --output text | tr -d '\n' > "$token"

  # 유지 관리 창: 수 18:00 UTC = 목 03:00 KST (ADR 02 "교체 시각 관리")
  aws elasticache create-replication-group \
    --replication-group-id "$CACHE_ID" \
    --replication-group-description "nsu-demo valkey" \
    --engine valkey --engine-version "$version" \
    --cache-node-type cache.t4g.micro \
    --num-cache-clusters 1 --preferred-cache-cluster-a-zs "$NSU_AZ" \
    --cache-parameter-group-name "$PROJECT-valkey" \
    --cache-subnet-group-name "$PROJECT-cache-subnets" \
    --security-group-ids "$(sg_id cache)" \
    --transit-encryption-enabled --at-rest-encryption-enabled \
    --auth-token "file://$token" \
    --snapshot-retention-limit 0 \
    --preferred-maintenance-window wed:18:00-wed:19:00 \
    --no-auto-minor-version-upgrade \
    --tags $(tags_kv "$CACHE_ID") >/dev/null
  log "ElastiCache 만드는 중(10분 안팎). 기다립니다"
  publish_cache
}

case "${1:-}" in
  db) whoami_check; require_vpc; create_db ;;
  cache) whoami_check; require_vpc; create_cache ;;
  all) whoami_check; require_vpc; create_db; create_cache ;;
  *) sed -n '2,15p' "$0"; exit 2 ;;
esac
