#!/usr/bin/env bash
# 시연 서버 팀 전용 접속(N5)용 클라이언트 인증서 CA.
# ADR docs/adr/demo_environment/02_aws_demo_infrastructure.md "팀 전용 접속(N5): 클라이언트 인증서".
#
# 운영자 컴퓨터에서만 실행한다. CA 개인키는 서버·Parameter Store·저장소에 두지 않는다.
#
#   team-ca.sh init                 CA 만들기 (개인키는 AES-256으로 암호화, 비밀번호를 묻는다)
#   team-ca.sh issue <이름>          기기 하나의 클라이언트 인증서와 .p12 만들기
#   team-ca.sh revoke <이름>         인증서 폐기 (그 뒤 crl 실행)
#   team-ca.sh crl                  폐기 목록(crl.pem) 다시 만들기
#   team-ca.sh list                 발급·폐기 목록 보기
#
# 서버에 올리는 파일은 ca.crt와 crl.pem 두 개뿐이다.
#
# 환경 변수
#   NSU_CA_DIR     CA 폴더 (기본 ~/.nsu-demo-ca)
#   NSU_CA_PASS    CA 개인키 비밀번호. 없으면 openssl이 터미널에서 묻는다. 자동 시험에서만 쓴다
#   NSU_P12_PASS   .p12 비밀번호. 없으면 openssl이 터미널에서 묻는다. 자동 시험에서만 쓴다
#   OPENSSL        openssl 실행 파일 (기본 openssl)
#
# 유효 기간: CA는 만든 날부터 180일(2026-12-05 결정). 인증서와 CRL은 CA와 같은 날 끝난다.
# 초기화 날짜가 그보다 늦어지면 그 전에 CA를 새로 만들고 다시 발급한다.
set -euo pipefail

CA_DIR="${NSU_CA_DIR:-$HOME/.nsu-demo-ca}"
OPENSSL="${OPENSSL:-openssl}"
CA_DAYS=180

die() { echo "team-ca: $*" >&2; exit 1; }

pass_in() {
  if [[ -n "${NSU_CA_PASS:-}" ]]; then echo "-passin env:NSU_CA_PASS"; fi
}

# genpkey는 출력 비밀번호를 -pass로 받는다
pass_genpkey() {
  if [[ -n "${NSU_CA_PASS:-}" ]]; then echo "-pass env:NSU_CA_PASS"; fi
}

pass_out_p12() {
  if [[ -n "${NSU_P12_PASS:-}" ]]; then echo "-passout env:NSU_P12_PASS"; fi
}

write_config() {
  cat > "$CA_DIR/openssl.cnf" <<EOF
[ ca ]
default_ca = team_ca

[ team_ca ]
dir               = $CA_DIR
database          = \$dir/index.txt
new_certs_dir     = \$dir/newcerts
certificate       = \$dir/ca.crt
private_key       = \$dir/private/ca.key
serial            = \$dir/serial
crlnumber         = \$dir/crlnumber
default_md        = sha256
policy            = policy_any
unique_subject    = yes
copy_extensions   = none

[ policy_any ]
commonName             = supplied
organizationName       = optional

[ req ]
distinguished_name = dn
prompt             = no

[ dn ]
CN = nsu-demo team CA
O  = nsu-demo

[ v3_ca ]
basicConstraints       = critical, CA:true, pathlen:0
keyUsage               = critical, keyCertSign, cRLSign
subjectKeyIdentifier   = hash

[ client_cert ]
basicConstraints       = critical, CA:false
keyUsage               = critical, digitalSignature
extendedKeyUsage       = clientAuth
subjectKeyIdentifier   = hash
authorityKeyIdentifier = keyid
EOF
}

require_ca() {
  [[ -f "$CA_DIR/ca.crt" && -f "$CA_DIR/private/ca.key" ]] || die "CA가 없습니다. 먼저 init을 실행하세요 ($CA_DIR)"
}

valid_name() {
  [[ "$1" =~ ^[a-z0-9][a-z0-9-]{0,40}$ ]] || die "이름은 영문 소문자·숫자·하이픈만 씁니다 (예: kang-macbook)"
}

# CA가 끝나는 시각(유닉스 초). init 때 기록한 파일을 읽는다(날짜 문자열 파싱은 OS마다 달라 쓰지 않는다).
ca_end_epoch() {
  [[ -f "$CA_DIR/ca_end_epoch" ]] || die "ca_end_epoch 파일이 없습니다 ($CA_DIR)"
  cat "$CA_DIR/ca_end_epoch"
}

# 유닉스 초 → openssl ca -enddate 형식(YYYYMMDDHHMMSSZ, UTC). macOS와 Linux의 date를 모두 쓴다.
fmt_epoch() {
  date -u -r "$1" +%Y%m%d%H%M%SZ 2>/dev/null || date -u -d "@$1" +%Y%m%d%H%M%SZ
}

# 인증서가 끝나는 시각: CA보다 1분 앞
ca_enddate() {
  fmt_epoch "$(( $(ca_end_epoch) - 60 ))"
}

# 오늘부터 CA가 끝나는 날까지 남은 일수 (CRL 다음 갱신 시각)
# 올림한다: 내림하면 CRL이 클라이언트 인증서보다 최대 하루 먼저 끝나 그 사이 팀 접속이 막힌다.
# 마지막 하루에도 폐기 목록은 갱신해야 하므로 만료된 CA만 거절한다
days_until_ca_end() {
  local secs=$(( $(ca_end_epoch) - $(date -u +%s) ))
  (( secs > 0 )) || die "CA가 이미 끝났습니다. CA를 새로 만드세요"
  echo $(( (secs + 86399) / 86400 ))
}

cmd_init() {
  [[ ! -e "$CA_DIR/ca.crt" ]] || die "이미 CA가 있습니다 ($CA_DIR). 새로 만들려면 폴더를 직접 옮기거나 지우세요"
  umask 077
  mkdir -p "$CA_DIR/private" "$CA_DIR/newcerts" "$CA_DIR/issued"
  chmod 700 "$CA_DIR" "$CA_DIR/private"
  : > "$CA_DIR/index.txt"
  echo 1000 > "$CA_DIR/serial"
  echo 1000 > "$CA_DIR/crlnumber"
  write_config
  # shellcheck disable=SC2046
  "$OPENSSL" genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -aes-256-cbc \
    $(pass_genpkey) -out "$CA_DIR/private/ca.key"
  echo $(( $(date -u +%s) + CA_DAYS * 86400 )) > "$CA_DIR/ca_end_epoch"
  # shellcheck disable=SC2046
  "$OPENSSL" req -new -x509 -config "$CA_DIR/openssl.cnf" -extensions v3_ca \
    -key "$CA_DIR/private/ca.key" $(pass_in) -days "$CA_DAYS" -sha256 -out "$CA_DIR/ca.crt"
  cmd_crl
  echo "CA를 만들었습니다: $CA_DIR (끝나는 날: $("$OPENSSL" x509 -in "$CA_DIR/ca.crt" -noout -enddate | cut -d= -f2))"
}

cmd_issue() {
  local name="${1:-}"
  [[ -n "$name" ]] || die "사용법: team-ca.sh issue <이름>"
  valid_name "$name"
  require_ca
  local out="$CA_DIR/issued/$name"
  ISSUE_OUT="$out"
  [[ ! -e "$out" ]] || die "이미 발급한 이름입니다: $name (폐기한 뒤 새 이름을 쓰세요)"
  umask 077
  mkdir -p "$out"
  # 서명 전에 실패하면(예: CA 비밀번호 오입력) 남은 폴더가 같은 이름의 재시도를 막는다. 서명 전이면 지운다
  # (함수가 끝난 뒤 실행되는 트랩은 지역 변수를 읽지 못하므로 전역 ISSUE_OUT을 쓴다)
  trap '[[ -s "$ISSUE_OUT/client.crt" ]] || rm -rf "$ISSUE_OUT"' EXIT
  "$OPENSSL" genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$out/client.key"
  "$OPENSSL" req -new -key "$out/client.key" -subj "/CN=$name/O=nsu-demo" -out "$out/client.csr"
  # shellcheck disable=SC2046
  "$OPENSSL" ca -batch -config "$CA_DIR/openssl.cnf" -extensions client_cert \
    $(pass_in) -enddate "$(ca_enddate)" -in "$out/client.csr" -out "$out/client.crt" -notext
  # shellcheck disable=SC2046
  "$OPENSSL" pkcs12 -export -name "nsu-demo $name" \
    -inkey "$out/client.key" -in "$out/client.crt" -certfile "$CA_DIR/ca.crt" \
    $(pass_out_p12) -out "$out/$name.p12"
  rm -f "$out/client.csr"
  trap - EXIT
  echo "발급했습니다: $out/$name.p12"
  echo "파일과 비밀번호는 직접 건네고 Slack·메일에 올리지 않습니다."
}

cmd_revoke() {
  local name="${1:-}"
  [[ -n "$name" ]] || die "사용법: team-ca.sh revoke <이름>"
  valid_name "$name"
  require_ca
  [[ -f "$CA_DIR/issued/$name/client.crt" ]] || die "발급 기록이 없습니다: $name"
  # shellcheck disable=SC2046
  "$OPENSSL" ca -config "$CA_DIR/openssl.cnf" $(pass_in) -revoke "$CA_DIR/issued/$name/client.crt"
  cmd_crl
  echo "폐기했습니다: $name. 새 crl.pem을 서버에 올리고 nginx를 다시 읽히세요."
}

cmd_crl() {
  require_ca
  # shellcheck disable=SC2046
  "$OPENSSL" ca -gencrl -config "$CA_DIR/openssl.cnf" $(pass_in) \
    -crldays "$(days_until_ca_end)" -out "$CA_DIR/crl.pem"
  echo "폐기 목록: $CA_DIR/crl.pem (다음 갱신: $("$OPENSSL" crl -in "$CA_DIR/crl.pem" -noout -nextupdate | cut -d= -f2))"
}

cmd_list() {
  require_ca
  echo "상태(V 유효, R 폐기) / 끝나는 날 / 이름"
  awk -F'\t' '{print $1, $2, $6}' "$CA_DIR/index.txt"
}

case "${1:-}" in
  init) cmd_init ;;
  issue) shift; cmd_issue "$@" ;;
  revoke) shift; cmd_revoke "$@" ;;
  crl) cmd_crl ;;
  list) cmd_list ;;
  *) sed -n '2,20p' "$0"; exit 2 ;;
esac
