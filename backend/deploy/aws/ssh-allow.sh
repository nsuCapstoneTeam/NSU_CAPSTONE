#!/usr/bin/env bash
# 운영자의 지금 공인 IP(/32)에 SSH 22번을 열고 닫는다 (NSU-151, ADR 02 "통신 경계", N7).
# 작업이 끝나면 remove로 지운다.
#
#   backend/deploy/aws/ssh-allow.sh add <운영자 이름>
#   backend/deploy/aws/ssh-allow.sh remove <운영자 이름>
#   backend/deploy/aws/ssh-allow.sh list
#
# 환경 변수
#   NSU_MY_IP   공인 IP를 직접 줄 때 (기본: https://checkip.amazonaws.com 조회)
set -euo pipefail
source "$(dirname "$0")/common.sh"

action="${1:-}"
who="${2:-}"
SG="$(sg_id ec2)"
[[ -n "$SG" ]] || die "EC2 보안 그룹이 없습니다. 10-network.sh를 먼저 실행하세요"

rules_of() { # 운영자 이름 → 그 설명을 단 22번 규칙의 CIDR 목록
  aws ec2 describe-security-groups --group-ids "$SG" --output text \
    --query "SecurityGroups[0].IpPermissions[?FromPort==\`22\`].IpRanges[] | [?Description=='ssh-$1'].CidrIp"
}

case "$action" in
  add)
    [[ "$who" =~ ^[a-z][a-z0-9-]*$ ]] || die "운영자 이름을 영문 소문자로 주세요"
    ip="${NSU_MY_IP:-$(curl -fsS -m 5 https://checkip.amazonaws.com | tr -d '[:space:]')}"
    [[ "$ip" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "공인 IP를 알지 못했습니다"
    aws ec2 authorize-security-group-ingress --group-id "$SG" --ip-permissions \
      "IpProtocol=tcp,FromPort=22,ToPort=22,IpRanges=[{CidrIp=$ip/32,Description=ssh-$who}]" >/dev/null
    log "22번 열림: $ip/32 ($who). 끝나면: $0 remove $who"
    ;;
  remove)
    [[ -n "$who" ]] || die "운영자 이름을 주세요"
    cidrs="$(rules_of "$who")" # 조회 실패는 여기서 멈춘다(for 안의 명령 치환은 실패를 삼킨다)
    for cidr in $cidrs; do
      aws ec2 revoke-security-group-ingress --group-id "$SG" --ip-permissions \
        "IpProtocol=tcp,FromPort=22,ToPort=22,IpRanges=[{CidrIp=$cidr}]" >/dev/null
      log "22번 닫음: $cidr ($who)"
    done
    ;;
  list)
    aws ec2 describe-security-groups --group-ids "$SG" --output table \
      --query 'SecurityGroups[0].IpPermissions[?FromPort==`22`].IpRanges[]'
    ;;
  *) sed -n '2,10p' "$0"; exit 2 ;;
esac
