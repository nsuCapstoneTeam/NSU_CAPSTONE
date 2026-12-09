#!/usr/bin/env bash
# 시연 AWS 스크립트 공통 부분(NSU-151). 다른 스크립트가 source 한다. 직접 실행하지 않는다.
# ADR docs/adr/demo_environment/02_aws_demo_infrastructure.md
#
# 계정 ID·이름을 넣지 않는다. 같은 스크립트를 다른 계정에서 다시 돌릴 수 있다.
# 리소스는 Name 태그(nsu-demo-...)로 찾고, 있으면 만들지 않는다(다시 실행해도 된다).
#
# 환경 변수
#   AWS_PROFILE     CLI 프로필 (기본 nsu-demo, aws sso login --profile nsu-demo 뒤)
#   NSU_REGION      리전 (기본 ap-northeast-2)
#   NSU_AZ          EC2·RDS·ElastiCache를 둘 영역 (기본 ap-northeast-2a)
#   NSU_AZ2         사설 서브넷 두 번째 영역 (기본 ap-northeast-2c, RDS 서브넷 그룹이 두 영역을 요구)
#   NSU_YES         1이면 비용 확인 질문을 건너뛴다 (쓰지 않는 것을 권한다)
set -euo pipefail

export AWS_PROFILE="${AWS_PROFILE:-nsu-demo}"
export AWS_REGION="${NSU_REGION:-ap-northeast-2}"
export AWS_PAGER=""
NSU_AZ="${NSU_AZ:-${AWS_REGION}a}"
NSU_AZ2="${NSU_AZ2:-${AWS_REGION}c}"
PROJECT=nsu-demo

# 진행 기록은 stderr로 낸다(함수의 stdout은 결과값만)
log() { echo "[$(date +%H:%M:%S)] $*" >&2; }
die() { echo "오류: $*" >&2; exit 1; }

# 비용이 드는 생성·삭제 앞에서 묻는다
confirm() {
  echo
  echo "$1"
  [[ "${NSU_YES:-0}" == 1 ]] && return 0
  local answer
  read -r -p "진행하려면 yes 입력: " answer
  [[ "$answer" == yes ]] || die "취소했습니다"
}

# --tags 값(EC2·ELB 형식이 아닌 Key=,Value= 형식)
tags_kv() { echo "Key=Project,Value=$PROJECT Key=Name,Value=$1"; }
# EC2 --tag-specifications 값
tag_spec() { echo "ResourceType=$1,Tags=[{Key=Project,Value=$PROJECT},{Key=Name,Value=$2}]"; }

# 결과가 None·빈 값이면 빈 문자열
nz() { [[ "$1" == None || "$1" == null ]] && echo "" || echo "$1"; }

# Name 태그로 EC2 계열 리소스 ID 찾기: ec2_find <describe 명령> <ID 경로> <이름>
# 조회가 실패하면(권한·통신) 없다고 보지 않고 실패로 돌려준다. 정상인 빈 결과만 빈 문자열이다.
ec2_find() {
  local out
  out="$(aws ec2 "$1" --filters "Name=tag:Name,Values=$3" "Name=tag:Project,Values=$PROJECT" \
    --query "$2" --output text)" || return
  nz "$out"
}

vpc_id() { ec2_find describe-vpcs 'Vpcs[0].VpcId' "$PROJECT-vpc"; }
subnet_id() { ec2_find describe-subnets 'Subnets[0].SubnetId' "$PROJECT-$1"; }
sg_id() { ec2_find describe-security-groups 'SecurityGroups[0].GroupId' "$PROJECT-$1"; }

require_vpc() {
  VPC_ID="$(vpc_id)"
  [[ -n "$VPC_ID" ]] || die "VPC가 없습니다. 10-network.sh를 먼저 실행하세요"
}

# 비밀값을 담을 임시 파일. 권한 600, 끝나면 지운다. 값은 file:// 로 넘겨 명령 인수에 남기지 않는다.
# 폴더와 정리 trap은 source 한 부모 셸에서 만든다. f="$(secret_file)" 처럼 명령 치환 안에서 만들면
# 서브셸이 끝날 때 폴더가 지워져 반환된 경로의 파일이 이미 없다.
SECRET_TMP_DIR="$(umask 077 && mktemp -d)"
trap 'rm -rf "$SECRET_TMP_DIR"' EXIT
secret_file() {
  (umask 077 && mktemp "$SECRET_TMP_DIR/s.XXXXXX")
}

# 무작위 비밀값을 파일에 쓴다(줄바꿈 없음). 16진수만 써서 RDS·ElastiCache 금지 문자를 피한다.
random_secret_to() { printf '%s' "$(openssl rand -hex 32)" > "$1"; }

# Parameter Store에 값 넣기: ssm_put <이름> <SecureString|String> <값 파일>. 이미 있으면 덮어쓰지 않는다.
ssm_put() {
  if aws ssm get-parameter --name "$1" --query Parameter.Name --output text >/dev/null 2>&1; then
    log "이미 있음, 그대로 둠: $1"
    return 0
  fi
  aws ssm put-parameter --name "$1" --type "$2" --value "file://$3" \
    --tags "Key=Project,Value=$PROJECT" >/dev/null
  log "넣음: $1 ($2)"
}

# 비밀이 아닌 값 넣기·바꾸기: ssm_put_plain <이름> <값>
ssm_put_plain() {
  aws ssm put-parameter --name "$1" --type String --value "$2" --overwrite >/dev/null
  aws ssm add-tags-to-resource --resource-type Parameter --resource-id "$1" \
    --tags "Key=Project,Value=$PROJECT" >/dev/null
  log "넣음: $1 = $2"
}

whoami_check() {
  local arn
  arn="$(aws sts get-caller-identity --query Arn --output text)" \
    || die "AWS에 로그인되어 있지 않습니다. aws sso login --profile $AWS_PROFILE"
  log "AWS 사용자: ${arn##*/} / 리전 $AWS_REGION"
}
