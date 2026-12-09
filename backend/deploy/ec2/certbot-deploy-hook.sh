#!/usr/bin/env bash
# certbot이 인증서를 받거나 갱신한 뒤 실행한다 (NSU-151, ADR 02 "서버 인증서").
# 새 인증서를 nginx가 읽는 폴더(/opt/nsu-demo/nginx/tls)에 복사하고 nginx를 다시 읽힌다.
# certbot의 live 폴더는 심볼릭 링크라 컨테이너에 그대로 연결하지 않고 파일을 복사한다.
#
#   certbot certonly --dns-route53 -d <도메인> --deploy-hook /opt/nsu-demo/bin/certbot-deploy-hook.sh
#
# certbot이 RENEWED_LINEAGE(/etc/letsencrypt/live/<도메인>)를 넘긴다.
set -euo pipefail

SRC="${RENEWED_LINEAGE:?certbot이 실행할 때만 씁니다}"
DST="${NSU_TLS_DIR:-/opt/nsu-demo/nginx/tls}"
COMPOSE="${NSU_COMPOSE_FILE:-/opt/nsu-demo/compose.yaml}"

install -d -m 700 "$DST"
install -m 644 "$SRC/fullchain.pem" "$DST/fullchain.pem.new"
install -m 600 "$SRC/privkey.pem" "$DST/privkey.pem.new"
mv -f "$DST/fullchain.pem.new" "$DST/fullchain.pem"
mv -f "$DST/privkey.pem.new" "$DST/privkey.pem"

# 조회 실패(예: 환경 파일에 필수 값 없음)를 "nginx 없음"으로 보고 넘기지 않고 훅을 실패시킨다
running="$(docker compose -f "$COMPOSE" ps --status running --services)"
if grep -qx nginx <<< "$running"; then
  docker compose -f "$COMPOSE" exec -T nginx nginx -t
  docker compose -f "$COMPOSE" exec -T nginx nginx -s reload
fi
echo "certbot-deploy-hook: 인증서를 ${DST}에 넣었습니다"
