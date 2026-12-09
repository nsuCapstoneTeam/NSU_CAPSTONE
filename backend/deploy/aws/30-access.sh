#!/usr/bin/env bash
# ⑤ S3 업로드 버킷, SSH 로그 그룹, EC2 인스턴스 역할 (NSU-151).
# ADR 02 "비밀값"·"서비스 배치", 배포 요구사항 D2·N7·S3.
# 버킷은 저장한 만큼만, 로그 그룹은 수집한 만큼만 요금이 든다. IAM은 요금이 없다.
#
#   backend/deploy/aws/30-access.sh
#
# 도메인을 산 뒤 NSU_DOMAIN=<도메인>으로 다시 실행하면 인증서 갱신용 Route 53 권한을 더한다.
#
# 인스턴스 역할(nsu-demo-ec2)에 주는 것
#   - /nsu-demo/ 바로 아래 값 읽기(ssm:GetParametersByPath). /nsu-demo-admin/은 읽지 못한다
#   - D2: private/ai-samples/·private/rights-evidence/에 PutObject·DeleteObject, 버킷에 GetBucketVersioning,
#     private/ai-samples/에만 GetObject(PR #335 머지로 음원 등록이 배포에 들어감). 서류 읽기 권한 없음
#   - N7: SSH 로그 그룹 하나에 로그 쓰기
#   - (NSU_DOMAIN이 있으면) 그 호스팅 영역의 _acme-challenge TXT 레코드만 바꾸기
# RDS·ElastiCache 관리 권한, Parameter Store 쓰기 권한은 주지 않는다.
set -euo pipefail
source "$(dirname "$0")/common.sh"
whoami_check

ACCOUNT_ID="$(aws sts get-caller-identity --query Account --output text)"
BUCKET="$PROJECT-uploads-$ACCOUNT_ID"
ROLE="$PROJECT-ec2"
LOG_GROUP="/$PROJECT/ssh"
DOMAIN="${NSU_DOMAIN:-}"

# --- S3: 비공개, 버전 관리 끔(D2, 기본값을 바꾸지 않는다), 기본 암호화 SSE-S3
if aws s3api head-bucket --bucket "$BUCKET" >/dev/null 2>&1; then
  log "버킷 있음: $BUCKET"
else
  aws s3api create-bucket --bucket "$BUCKET" \
    --create-bucket-configuration "LocationConstraint=$AWS_REGION" >/dev/null
  log "버킷 만듦: $BUCKET"
fi
aws s3api put-public-access-block --bucket "$BUCKET" --public-access-block-configuration \
  BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
aws s3api put-bucket-ownership-controls --bucket "$BUCKET" \
  --ownership-controls 'Rules=[{ObjectOwnership=BucketOwnerEnforced}]'
aws s3api put-bucket-tagging --bucket "$BUCKET" \
  --tagging "TagSet=[{Key=Project,Value=$PROJECT},{Key=Name,Value=$BUCKET}]"
# 조회 실패를 "켠 적 없음"으로 보지 않도록 결과를 먼저 받는다
versioning_raw="$(aws s3api get-bucket-versioning --bucket "$BUCKET" --query Status --output text)"
versioning="$(nz "$versioning_raw")"
[[ -z "$versioning" ]] || die "버킷 버전 관리 상태가 '$versioning'입니다. D2는 켠 적이 없어야 합니다"
log "버킷 버전 관리: 켠 적 없음(D2)"

ssm_put_plain /nsu-demo/MUSIC_STORAGE_ENABLED true
ssm_put_plain /nsu-demo/MUSIC_STORAGE_BUCKET "$BUCKET"
ssm_put_plain /nsu-demo/MUSIC_STORAGE_REGION "$AWS_REGION"

# --- N7: SSH 접속 기록 사본, 보관 400일
if [[ -z "$(nz "$(aws logs describe-log-groups --log-group-name-prefix "$LOG_GROUP" \
    --query "logGroups[?logGroupName=='$LOG_GROUP'].logGroupName | [0]" --output text)")" ]]; then
  aws logs create-log-group --log-group-name "$LOG_GROUP" --tags "Project=$PROJECT"
  log "로그 그룹 만듦: $LOG_GROUP"
fi
aws logs put-retention-policy --log-group-name "$LOG_GROUP" --retention-in-days 400

# --- 인스턴스 역할
TRUST='{"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"Service":"ec2.amazonaws.com"},"Action":"sts:AssumeRole"}]}'
if ! aws iam get-role --role-name "$ROLE" >/dev/null 2>&1; then
  aws iam create-role --role-name "$ROLE" --assume-role-policy-document "$TRUST" \
    --tags "Key=Project,Value=$PROJECT" >/dev/null
  log "역할 만듦: $ROLE"
fi
if ! aws iam get-instance-profile --instance-profile-name "$ROLE" >/dev/null 2>&1; then
  aws iam create-instance-profile --instance-profile-name "$ROLE" \
    --tags "Key=Project,Value=$PROJECT" >/dev/null
  log "인스턴스 프로필 만듦: $ROLE"
fi
# 프로필만 만들고 역할 연결이 실패한 경우를 위해 연결은 따로 확인한다
if [[ -z "$(nz "$(aws iam get-instance-profile --instance-profile-name "$ROLE" \
    --query "InstanceProfile.Roles[?RoleName=='$ROLE'].RoleName | [0]" --output text)")" ]]; then
  aws iam add-role-to-instance-profile --instance-profile-name "$ROLE" --role-name "$ROLE"
  log "인스턴스 프로필에 역할 연결: $ROLE"
fi

ARN_PARAM="arn:aws:ssm:$AWS_REGION:$ACCOUNT_ID:parameter/$PROJECT"
ARN_BUCKET="arn:aws:s3:::$BUCKET"
ARN_LOG="arn:aws:logs:$AWS_REGION:$ACCOUNT_ID:log-group:$LOG_GROUP"

route53_statements=""
if [[ -n "$DOMAIN" ]]; then
  ZONE_ID="$(nz "$(aws route53 list-hosted-zones-by-name --dns-name "$DOMAIN" \
    --query "HostedZones[?Name=='$DOMAIN.'].Id | [0]" --output text)")"
  [[ -n "$ZONE_ID" ]] || die "호스팅 영역을 찾지 못했습니다: $DOMAIN"
  ZONE_ID="${ZONE_ID#/hostedzone/}"
  route53_statements=$(cat <<EOF
,
    {"Sid":"AcmeChallengeOnly","Effect":"Allow","Action":"route53:ChangeResourceRecordSets",
     "Resource":"arn:aws:route53:::hostedzone/$ZONE_ID",
     "Condition":{"ForAllValues:StringEquals":{
       "route53:ChangeResourceRecordSetsNormalizedRecordNames":["_acme-challenge.$DOMAIN"],
       "route53:ChangeResourceRecordSetsRecordTypes":["TXT"]}}},
    {"Sid":"AcmeLookup","Effect":"Allow","Action":["route53:GetChange","route53:ListHostedZones"],"Resource":"*"}
EOF
)
  log "Route 53 권한 포함: $DOMAIN ($ZONE_ID)"
else
  # 이미 Route 53 문장이 들어간 정책을 도메인 없이 덮어쓰면 인증서 갱신 권한이 사라진다
  if sids="$(aws iam get-role-policy --role-name "$ROLE" --policy-name "$PROJECT-ec2" \
      --query 'PolicyDocument.Statement[].Sid' --output text 2>&1)"; then
    [[ "$sids" != *AcmeChallengeOnly* ]] \
      || die "역할 정책에 이미 Route 53 권한이 있습니다. 지우지 않으려면 NSU_DOMAIN을 넣고 다시 실행하세요"
  elif [[ "$sids" != *"(NoSuchEntity)"* ]]; then
    die "역할 정책 조회 실패: $sids"
  fi
  log "NSU_DOMAIN 없음: Route 53 권한은 도메인을 산 뒤 다시 실행해 더합니다"
fi

POLICY=$(cat <<EOF
{
  "Version": "2012-10-17",
  "Statement": [
    {"Sid":"ReadDemoParameters","Effect":"Allow","Action":"ssm:GetParametersByPath",
     "Resource":"$ARN_PARAM"},
    {"Sid":"UploadWriteDelete","Effect":"Allow","Action":["s3:PutObject","s3:DeleteObject"],
     "Resource":["$ARN_BUCKET/private/ai-samples/*","$ARN_BUCKET/private/rights-evidence/*"]},
    {"Sid":"AiSampleRead","Effect":"Allow","Action":"s3:GetObject",
     "Resource":"$ARN_BUCKET/private/ai-samples/*"},
    {"Sid":"VersioningCheck","Effect":"Allow","Action":"s3:GetBucketVersioning",
     "Resource":"$ARN_BUCKET"},
    {"Sid":"SshLog","Effect":"Allow",
     "Action":["logs:CreateLogStream","logs:PutLogEvents","logs:DescribeLogStreams"],
     "Resource":["$ARN_LOG","$ARN_LOG:log-stream:*"]}$route53_statements
  ]
}
EOF
)
aws iam put-role-policy --role-name "$ROLE" --policy-name "$PROJECT-ec2" --policy-document "$POLICY"
log "역할 정책 넣음: $ROLE"

log "끝. 비밀값은 put-secret.sh로 넣습니다"
