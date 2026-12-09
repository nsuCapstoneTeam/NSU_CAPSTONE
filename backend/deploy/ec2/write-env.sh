#!/usr/bin/env bash
# backend 환경 파일 만들기 (NSU-151). ADR 02 "비밀값 / 읽는 길", 배포 요구사항 S3.
# EC2 인스턴스 역할로 Parameter Store /nsu-demo/ 바로 아래 값을 읽어 메모리 파일 시스템(/run)에 쓴다.
# 파라미터 이름의 마지막 부분이 환경 변수 이름이다(/nsu-demo/REDIS_HOST → REDIS_HOST=값).
#
#   sudo /opt/nsu-demo/bin/write-env.sh
#
# - 파일은 root만 읽는다(폴더 700, 파일 600). 새 파일로 쓴 뒤 이름을 바꿔 반쯤 쓴 파일이 보이지 않게 한다.
# - 값은 명령 인수·화면·로그에 내지 않는다. 화면에는 변수 이름만 낸다.
# - Compose는 이 파일을 format: raw로 읽는다(따옴표·$를 해석하지 않는다). 그래서 값을 따옴표로 감싸지 않고,
#   한 줄에 담을 수 없는 값(줄바꿈)은 거절한다.
# - /run은 재부팅하면 비워진다. 재부팅 뒤 backend를 띄우기 전에 다시 실행한다.
#
# 환경 변수
#   NSU_ENV_FILE        만들 파일 (기본 /run/nsu-demo/backend.env)
#   NSU_PARAM_PATH      읽을 경로 (기본 /nsu-demo)
#   NSU_AWS_CLI         aws 명령 (기본 aws)
#   NSU_FORBIDDEN_PATTERN  있으면 실패할 이름의 정규식 (기본 DEFAULT_FORBIDDEN)
#   NSU_REQUIRED_KEYS   없으면 실패할 이름들 (기본: backend가 기본값 없이 요구하거나 비어 있으면 시작·로그인이 안 되는 값.
#                       아래 DEFAULT_REQUIRED 목록. 시험은 짧은 목록을 넘긴다)
set -euo pipefail

ENV_FILE="${NSU_ENV_FILE:-/run/nsu-demo/backend.env}"
PARAM_PATH="${NSU_PARAM_PATH:-/nsu-demo}"
read -r -a AWS_CLI <<< "${NSU_AWS_CLI:-aws}"
# 기본값 없는 ${...} 자리(application.properties·config/*.properties)와 인증 토큰 비밀. 이름만 있고 값은 Parameter Store에 있다.
DEFAULT_REQUIRED="POSTGRES_HOST POSTGRES_USER SPRING_DATASOURCE_PASSWORD REDIS_HOST SPRING_DATA_REDIS_PASSWORD
  JWT_ACCESS_TOKEN_SECRET IDENTITY_NAME_ENCRYPTION_KEY IDENTITY_VERIFICATION_PROVIDER
  PORTONE_API_SECRET PORTONE_STORE_ID PORTONE_CHANNEL_KEY PORTONE_TEST_CHANNEL_PG_PROVIDER PORTONE_TEST_CHANNEL_PG_MERCHANT_ID
  SIGNUP_REQUIRED_TERMS SIGNUP_VERIFICATION_HMAC_SECRET RECOMMENDATION_AI_BASE_URL"
REQUIRED="${NSU_REQUIRED_KEYS:-$DEFAULT_REQUIRED}"
# 시연 서버에 두지 않을 값(배포 요구사항 S8·S11·L4, T42, logging ADR Decision 9의 형식·파일·로컬 모드·디버그 변수).
# 앱 패키지(com.nsu.capstone) 밖의 LOGGING_LEVEL_*(ROOT 포함)는 ADR 대로 막고, 앱 패키지 레벨(LOGGING_LEVEL_COM_NSU_CAPSTONE*)은 허용한다. 있으면 환경 파일을 만들지 않고 이름만 알린다.
DEFAULT_FORBIDDEN='^(SPRING_FLYWAY_(URL|USER)|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|LOG_[A-Z0-9_]*|LOGGING_(STRUCTURED_FORMAT_CONSOLE|FILE_NAME|FILE_PATH|CONFIG)|NSU_LOGGING_LOCAL_MODE|SPRING_APPLICATION_JSON|LOGGING_LEVEL_(?!COM_NSU_CAPSTONE(?:_|$))[A-Z0-9_]*|DEBUG|TRACE|APP_SCHEDULING_ENABLED|[A-Z0-9_]*NOTIFY_?ACTIVE[A-Z0-9_]*)$'

dir="$(dirname "$ENV_FILE")"
(umask 077 && mkdir -p "$dir")
chmod 700 "$dir"

tmp="$(umask 077 && mktemp "$dir/.backend.env.XXXXXX")"
trap 'rm -f "$tmp"' EXIT

# 값은 파이프로만 지나간다. CLI가 다음 쪽 읽기를 알아서 한다.
"${AWS_CLI[@]}" ssm get-parameters-by-path --path "$PARAM_PATH" --with-decryption \
    --query 'Parameters[].[Name,Value]' --output json \
  | NSU_REQUIRED_KEYS="$REQUIRED" NSU_FORBIDDEN_PATTERN="${NSU_FORBIDDEN_PATTERN:-$DEFAULT_FORBIDDEN}" python3 -c '
import json, os, re, sys
rows = json.load(sys.stdin) or []
out, names = [], []
for name, value in rows:
    key = name.rsplit("/", 1)[-1]
    if not re.fullmatch(r"[A-Z][A-Z0-9_]*", key):
        sys.exit(f"환경 변수 이름이 될 수 없는 파라미터: {name}")
    if any(c in value for c in "\r\n\0"):
        sys.exit(f"한 줄이 아닌 값은 넣을 수 없습니다: {key}")
    if re.fullmatch(os.environ["NSU_FORBIDDEN_PATTERN"], key):
        sys.exit(f"시연 서버에 두지 않는 값입니다: {key}")
    out.append(f"{key}={value}\n")
    names.append(key)
missing = [k for k in os.environ["NSU_REQUIRED_KEYS"].split() if k not in names]
if missing:
    sys.exit("없는 값: " + " ".join(missing))
sys.stdout.write("".join(sorted(out)))
print("변수: " + " ".join(sorted(names)), file=sys.stderr)
' > "$tmp"

mv -f "$tmp" "$ENV_FILE"
trap - EXIT
echo "환경 파일을 썼습니다: $ENV_FILE ($(wc -l < "$ENV_FILE" | tr -d ' ')개)"
