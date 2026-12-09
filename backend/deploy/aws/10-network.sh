#!/usr/bin/env bash
# ③ VPC·서브넷·인터넷 게이트웨이·보안 그룹 (NSU-151). 이 단계는 요금이 들지 않는다.
# ADR 02 "통신 경계": 밖에서 들어오는 길은 EC2의 443·80과 운영자의 22(ssh-allow.sh로 그때만)뿐이다.
# DB와 Redis는 인터넷 경로가 없는 사설 서브넷에 두고 EC2 보안 그룹에서만 받는다. NAT는 만들지 않는다.
#
#   backend/deploy/aws/10-network.sh
set -euo pipefail
source "$(dirname "$0")/common.sh"
whoami_check

CIDR_VPC=10.80.0.0/16
CIDR_PUBLIC=10.80.0.0/24
CIDR_PRIVATE_A=10.80.10.0/24
CIDR_PRIVATE_C=10.80.11.0/24

VPC_ID="$(vpc_id)"
if [[ -z "$VPC_ID" ]]; then
  VPC_ID="$(aws ec2 create-vpc --cidr-block "$CIDR_VPC" \
    --tag-specifications "$(tag_spec vpc "$PROJECT-vpc")" --query Vpc.VpcId --output text)"
  aws ec2 wait vpc-available --vpc-ids "$VPC_ID"
  aws ec2 modify-vpc-attribute --vpc-id "$VPC_ID" --enable-dns-support '{"Value":true}'
  aws ec2 modify-vpc-attribute --vpc-id "$VPC_ID" --enable-dns-hostnames '{"Value":true}'
  log "VPC 만듦: $VPC_ID"
else
  log "VPC 있음: $VPC_ID"
fi

make_subnet() { # 이름 CIDR 영역
  local id
  id="$(subnet_id "$1")" || return
  if [[ -z "$id" ]]; then
    id="$(aws ec2 create-subnet --vpc-id "$VPC_ID" --cidr-block "$2" --availability-zone "$3" \
      --tag-specifications "$(tag_spec subnet "$PROJECT-$1")" --query Subnet.SubnetId --output text)" || return
    log "서브넷 만듦: $1 $id ($3)"
  else
    log "서브넷 있음: $1 $id"
  fi
  echo "$id"
}
PUBLIC_ID="$(make_subnet public "$CIDR_PUBLIC" "$NSU_AZ")"
make_subnet private-a "$CIDR_PRIVATE_A" "$NSU_AZ" >/dev/null
make_subnet private-c "$CIDR_PRIVATE_C" "$NSU_AZ2" >/dev/null

# 인터넷 게이트웨이와 공개 서브넷의 경로. 사설 서브넷은 VPC 기본 경로표(로컬만)를 그대로 쓴다.
IGW_ID="$(ec2_find describe-internet-gateways 'InternetGateways[0].InternetGatewayId' "$PROJECT-igw")"
if [[ -z "$IGW_ID" ]]; then
  IGW_ID="$(aws ec2 create-internet-gateway \
    --tag-specifications "$(tag_spec internet-gateway "$PROJECT-igw")" \
    --query InternetGateway.InternetGatewayId --output text)"
  log "인터넷 게이트웨이 만듦: $IGW_ID"
fi
# 만든 뒤 연결이 실패했다면 다시 실행할 때 이어서 연결한다
if [[ -z "$(nz "$(aws ec2 describe-internet-gateways --internet-gateway-ids "$IGW_ID" \
    --query "InternetGateways[0].Attachments[?VpcId=='$VPC_ID'].VpcId | [0]" --output text)")" ]]; then
  aws ec2 attach-internet-gateway --internet-gateway-id "$IGW_ID" --vpc-id "$VPC_ID"
  log "인터넷 게이트웨이를 VPC에 연결함: $IGW_ID"
fi

RT_ID="$(ec2_find describe-route-tables 'RouteTables[0].RouteTableId' "$PROJECT-public-rt")"
if [[ -z "$RT_ID" ]]; then
  RT_ID="$(aws ec2 create-route-table --vpc-id "$VPC_ID" \
    --tag-specifications "$(tag_spec route-table "$PROJECT-public-rt")" \
    --query RouteTable.RouteTableId --output text)"
  log "공개 경로표 만듦: $RT_ID"
fi
# 경로와 서브넷 연결은 경로표가 이미 있어도 빠진 것만 채운다(만든 뒤 중간에 실패한 경우)
if [[ -z "$(nz "$(aws ec2 describe-route-tables --route-table-ids "$RT_ID" \
    --query "RouteTables[0].Routes[?DestinationCidrBlock=='0.0.0.0/0'].GatewayId | [0]" --output text)")" ]]; then
  aws ec2 create-route --route-table-id "$RT_ID" --destination-cidr-block 0.0.0.0/0 \
    --gateway-id "$IGW_ID" >/dev/null
  log "기본 경로 추가: $RT_ID"
fi
if [[ -z "$(nz "$(aws ec2 describe-route-tables --route-table-ids "$RT_ID" \
    --query "RouteTables[0].Associations[?SubnetId=='$PUBLIC_ID'].SubnetId | [0]" --output text)")" ]]; then
  aws ec2 associate-route-table --route-table-id "$RT_ID" --subnet-id "$PUBLIC_ID" >/dev/null
  log "공개 서브넷 연결: $RT_ID"
fi
aws ec2 modify-subnet-attribute --subnet-id "$PUBLIC_ID" --no-map-public-ip-on-launch

make_sg() { # 이름 설명
  local id
  id="$(sg_id "$1")" || return
  if [[ -z "$id" ]]; then
    id="$(aws ec2 create-security-group --vpc-id "$VPC_ID" --group-name "$PROJECT-$1" \
      --description "$2" --tag-specifications "$(tag_spec security-group "$PROJECT-$1")" \
      --query GroupId --output text)" || return
    log "보안 그룹 만듦: $1 $id"
  fi
  echo "$id"
}
SG_EC2="$(make_sg ec2 'nsu-demo EC2: 443/80 from anywhere, 22 operator IP only')"
SG_DB="$(make_sg db 'nsu-demo RDS: 5432 from EC2 SG only')"
SG_CACHE="$(make_sg cache 'nsu-demo ElastiCache: 6379 from EC2 SG only')"

# 규칙이 이미 있으면 AWS가 Duplicate 오류를 낸다. 그 오류만 넘긴다.
allow() {
  local out
  if ! out="$(aws ec2 authorize-security-group-ingress "$@" 2>&1 >/dev/null)"; then
    [[ "$out" == *InvalidPermission.Duplicate* ]] || die "$out"
  fi
}
allow --group-id "$SG_EC2" --ip-permissions \
  'IpProtocol=tcp,FromPort=443,ToPort=443,IpRanges=[{CidrIp=0.0.0.0/0,Description=https}]' \
  'IpProtocol=tcp,FromPort=80,ToPort=80,IpRanges=[{CidrIp=0.0.0.0/0,Description=http-redirect}]'
allow --group-id "$SG_DB" --ip-permissions \
  "IpProtocol=tcp,FromPort=5432,ToPort=5432,UserIdGroupPairs=[{GroupId=$SG_EC2,Description=from-ec2}]"
allow --group-id "$SG_CACHE" --ip-permissions \
  "IpProtocol=tcp,FromPort=6379,ToPort=6379,UserIdGroupPairs=[{GroupId=$SG_EC2,Description=from-ec2}]"

# DB·Redis 보안 그룹의 기본 나가는 규칙(모두 허용)을 지운다. 응답은 상태 기반이라 막히지 않는다.
# 규칙이 이미 없으면(InvalidPermission.NotFound) 넘기고, 권한 오류 같은 나머지는 멈춘다.
for sg in "$SG_DB" "$SG_CACHE"; do
  if ! out="$(aws ec2 revoke-security-group-egress --group-id "$sg" \
      --ip-permissions 'IpProtocol=-1,IpRanges=[{CidrIp=0.0.0.0/0}]' 2>&1 >/dev/null)"; then
    [[ "$out" == *InvalidPermission.NotFound* ]] || die "$out"
  fi
done

log "끝. 확인: backend/deploy/aws/status.sh"
