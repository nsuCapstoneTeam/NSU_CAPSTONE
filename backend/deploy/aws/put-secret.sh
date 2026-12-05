#!/usr/bin/env bash
# 비밀값 하나를 Parameter Store /nsu-demo/<이름>에 SecureString으로 넣는다 (NSU-151, 배포 요구사항 S3).
# 값은 화면에 보이지 않게 입력받고, 명령 인수·셸 기록·로그에 남기지 않는다.
#
#   backend/deploy/aws/put-secret.sh JWT_ACCESS_TOKEN_SECRET
#   backend/deploy/aws/put-secret.sh --overwrite PORTONE_API_SECRET
#
# 이름은 backend 환경 변수 이름 그대로 쓴다(환경 파일을 만들 때 /nsu-demo/<이름> → <이름>=값).
set -euo pipefail
source "$(dirname "$0")/common.sh"

overwrite=()
if [[ "${1:-}" == --overwrite ]]; then overwrite=(--overwrite); shift; fi
name="${1:-}"
[[ "$name" =~ ^[A-Z][A-Z0-9_]*$ ]] || { sed -n '2,8p' "$0"; exit 2; }
whoami_check

f="$(secret_file)"
read -r -s -p "$name 값(보이지 않음): " value; echo
[[ -n "$value" ]] || die "값이 비었습니다"
printf '%s' "$value" > "$f"
unset value

if [[ ${#overwrite[@]} -eq 0 ]] && aws ssm get-parameter --name "/$PROJECT/$name" >/dev/null 2>&1; then
  die "이미 있습니다. 바꾸려면 --overwrite"
fi
aws ssm put-parameter --name "/$PROJECT/$name" --type SecureString --value "file://$f" \
  ${overwrite[@]+"${overwrite[@]}"} >/dev/null
aws ssm add-tags-to-resource --resource-type Parameter --resource-id "/$PROJECT/$name" \
  --tags "Key=Project,Value=$PROJECT" >/dev/null
log "넣음: /$PROJECT/$name (값은 출력하지 않음)"
