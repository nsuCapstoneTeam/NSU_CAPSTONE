#!/usr/bin/env bash
# ⑥ EC2 호스트와 Elastic IP (NSU-151). 요금이 든다(ADR 02 "비용과 예산").
# ADR 02 "서비스 배치": t3.small, gp3 20GiB, Ubuntu 24.04 LTS, IMDSv2 필수(hop limit 2), 공개 서브넷, Elastic IP.
#
#   NSU_SSH_KEYS_DIR=<폴더> backend/deploy/aws/40-ec2.sh
#
# N7: 운영자마다 Ubuntu 계정을 따로 만든다. 폴더 안의 <계정>.pub 파일 하나가 계정 하나다
# (예: kang.pub, dongyeop.pub). 공개키만 받고 비밀번호 로그인은 끈다. AWS 키 페어는 쓰지 않는다.
# Docker·CloudWatch 에이전트 등 호스트 설정은 이 스크립트 밖(runbook)에서 한다.
set -euo pipefail
source "$(dirname "$0")/common.sh"

KEYS_DIR="${NSU_SSH_KEYS_DIR:-}"
NAME="$PROJECT-ec2"
AMI_PARAM=/aws/service/canonical/ubuntu/server/24.04/stable/current/amd64/hvm/ebs-gp3/ami-id

whoami_check
require_vpc

INSTANCE_ID="$(nz "$(aws ec2 describe-instances \
  --filters "Name=tag:Name,Values=$NAME" "Name=tag:Project,Values=$PROJECT" \
            "Name=instance-state-name,Values=pending,running,stopping,stopped" \
  --query 'Reservations[0].Instances[0].InstanceId' --output text)")"

if [[ -z "$INSTANCE_ID" ]]; then
  [[ -d "$KEYS_DIR" ]] || die "NSU_SSH_KEYS_DIR에 운영자 공개키 폴더를 주세요"
  shopt -s nullglob
  keys=("$KEYS_DIR"/*.pub)
  (( ${#keys[@]} > 0 )) || die "공개키(<계정>.pub)가 없습니다: $KEYS_DIR"

  userdata="$(secret_file)"
  {
    echo "#cloud-config"
    echo "ssh_pwauth: false"
    echo "disable_root: true"
    echo "users:"
    for k in "${keys[@]}"; do
      user="$(basename "$k" .pub)"
      [[ "$user" =~ ^[a-z][a-z0-9-]{0,30}$ ]] || die "계정 이름이 올바르지 않습니다: $user"
      echo "  - name: $user"
      echo "    groups: [sudo]"
      echo "    shell: /bin/bash"
      echo "    sudo: ALL=(ALL) NOPASSWD:ALL"
      echo "    lock_passwd: true"
      echo "    ssh_authorized_keys:"
      echo "      - $(head -1 "$k")"
    done
  } > "$userdata"

  ami="$(aws ssm get-parameter --name "$AMI_PARAM" --query Parameter.Value --output text)"
  confirm "EC2 t3.small(Ubuntu 24.04, $ami), gp3 20GiB, $NSU_AZ 공개 서브넷을 만듭니다. 운영자: $(for k in "${keys[@]}"; do basename "$k" .pub; done | paste -sd, -). 월 약 \$21(ADR 02)."

  INSTANCE_ID="$(aws ec2 run-instances \
    --image-id "$ami" --instance-type t3.small \
    --subnet-id "$(subnet_id public)" --security-group-ids "$(sg_id ec2)" \
    --iam-instance-profile "Name=$PROJECT-ec2" \
    --metadata-options HttpTokens=required,HttpPutResponseHopLimit=2,HttpEndpoint=enabled \
    --block-device-mappings 'DeviceName=/dev/sda1,Ebs={VolumeSize=20,VolumeType=gp3,Encrypted=true,DeleteOnTermination=true}' \
    --credit-specification CpuCredits=standard \
    --user-data "file://$userdata" \
    --tag-specifications "$(tag_spec instance "$NAME")" "$(tag_spec volume "$NAME")" \
    --query 'Instances[0].InstanceId' --output text)"
  log "EC2 만드는 중: $INSTANCE_ID"
  aws ec2 wait instance-running --instance-ids "$INSTANCE_ID"
else
  log "EC2 있음: $INSTANCE_ID"
fi

ALLOC_ID="$(ec2_find describe-addresses 'Addresses[0].AllocationId' "$PROJECT-eip")"
if [[ -z "$ALLOC_ID" ]]; then
  confirm "Elastic IP 하나를 받습니다. 월 약 \$3.65."
  ALLOC_ID="$(aws ec2 allocate-address --domain vpc \
    --tag-specifications "$(tag_spec elastic-ip "$PROJECT-eip")" --query AllocationId --output text)"
fi
aws ec2 associate-address --allocation-id "$ALLOC_ID" --instance-id "$INSTANCE_ID" >/dev/null
ip="$(aws ec2 describe-addresses --allocation-ids "$ALLOC_ID" --query 'Addresses[0].PublicIp' --output text)"
log "Elastic IP: $ip (AI 서버 허용 목록과 도메인 A 레코드에 씁니다)"
log "SSH: backend/deploy/aws/ssh-allow.sh add <계정> 뒤 ssh <계정>@$ip"
