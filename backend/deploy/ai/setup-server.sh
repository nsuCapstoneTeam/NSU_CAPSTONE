#!/usr/bin/env bash
# 시연 AI 서버의 첫 설치 (NSU-230). Docker, 설정 파일, AI 이미지, 모델 캐시를 준비한다. 다시 돌려도 된다.
# AI EC2에서 compose.override.yaml, ai.env.example과 같은 폴더에 두고 sudo bash setup-server.sh
# DB 비밀번호, migration, 서버 켜기는 하지 않는다. 절차: docs/runbook/demo_ai_server.md
set -euo pipefail

AI_REPO=https://github.com/nsuCapstoneTeam/NSU_CAPSTONE_AI.git
AI_COMMIT=e04d285471540dfbc32e2eb56e729f44d97098d1
HERE="$(cd "$(dirname "$0")" && pwd)"
SRC=/opt/nsu-ai-src
APP=/opt/nsu-ai

(( EUID == 0 )) || { echo "sudo bash setup-server.sh 로 실행하세요" >&2; exit 1; }
for f in compose.override.yaml ai.env.example; do
  [[ -f "$HERE/$f" ]] || { echo "$f 이 $HERE 에 없습니다" >&2; exit 1; }
done

echo "== 1/4 Docker 설치"
if ! docker compose version >/dev/null 2>&1; then
  # https://docs.docker.com/engine/install/ubuntu/ 의 apt 저장소 방법
  apt-get update
  apt-get install -y ca-certificates curl git
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  cat > /etc/apt/sources.list.d/docker.sources <<EOF
Types: deb
URIs: https://download.docker.com/linux/ubuntu
Suites: $(. /etc/os-release && echo "${UBUNTU_CODENAME:-$VERSION_CODENAME}")
Components: stable
Architectures: $(dpkg --print-architecture)
Signed-By: /etc/apt/keyrings/docker.asc
EOF
  apt-get update
  apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
fi

echo "== 2/4 설정 파일"
[[ -d "$SRC/.git" ]] || git clone -q "$AI_REPO" "$SRC"
git -C "$SRC" fetch -q origin
git -C "$SRC" checkout -q "$AI_COMMIT"
install -d -m 755 "$APP"
install -m 644 "$SRC/compose.yaml" "$HERE/compose.override.yaml" "$APP/"
if [[ ! -f "$APP/.env" ]]; then
  token="$(curl -fsS -X PUT http://169.254.169.254/latest/api/token -H 'X-aws-ec2-metadata-token-ttl-seconds: 60')"
  ip="$(curl -fsS -H "X-aws-ec2-metadata-token: $token" http://169.254.169.254/latest/meta-data/local-ipv4)"
  # 쓰다가 끊기면 다음 실행이 반쯤 쓴 .env를 그대로 쓴다. 임시 파일(권한 600)에 다 쓴 뒤 옮긴다.
  tmp="$(mktemp "$APP/.env.XXXXXX")"
  sed "s/^AI_BIND_IP=.*/AI_BIND_IP=$ip/" "$HERE/ai.env.example" > "$tmp"
  mv "$tmp" "$APP/.env"
fi

echo "== 3/4 AI 이미지 받기 (약 3GB)"
image="$(sed -n 's/^AI_IMAGE=//p' "$APP/.env")"
docker pull "$image"
revision="$(docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$image")"
[[ "$revision" == "$AI_COMMIT" ]] || { echo "AI 이미지의 커밋($revision)과 AI_COMMIT($AI_COMMIT)이 다릅니다" >&2; exit 1; }

echo "== 4/4 모델 내려받기 (약 1.2GB, 가장 오래 걸립니다)"
# 모델 캐시는 개발 이미지의 도구로 채운다(AI 저장소 docs/guides/DEVELOPMENT_ENVIRONMENT.md).
# project 이름을 실행용(nsu-ai)과 같게 해야 같은 volume을 쓴다. DB 값은 compose 보간을 통과하기 위한 자리 값이다.
dev() {
  DB_HOST=unused DB_PASSWORD=unused docker compose -p nsu-ai --project-directory "$SRC" \
    -f "$SRC/compose.yaml" -f "$SRC/compose.dev.yaml" "$@"
}
dev build ai
dev run --rm --no-deps ai python -m scripts.embedding.validate_calibration_text_embeddings --prepare-resources

# AI 코드(AI_COMMIT)는 체크포인트의 실제 경로에서 revision을 읽는다. 모델 캐시의 symlink를 그대로 두면
# blobs/ 경로로 풀려 음원 등록만 500(audio_checkpoint_revision_mismatch)이 된다. 같은 파일의 hard link로 바꾼다.
# 모델 revision이 바뀌면 snapshot 폴더가 늘어나므로 revision을 적지 않고 모두 본다.
snapshots="$(docker volume inspect -f '{{.Mountpoint}}' nsu-ai_huggingface_cache)/hub/models--microsoft--msclap/snapshots"
found=0
for checkpoint in "$snapshots"/*/CLAP_weights_2023.pth; do
  [[ -f "$checkpoint" ]] || continue
  found=1
  if [[ -L "$checkpoint" ]]; then
    ln -f "$(readlink -f "$checkpoint")" "$checkpoint.tmp"
    mv -fT "$checkpoint.tmp" "$checkpoint"
  fi
done
(( found )) || { echo "모델 파일이 없습니다: $snapshots" >&2; exit 1; }

echo
echo "설치 완료. 서버 사설 IP: $(sed -n 's/^AI_BIND_IP=//p' "$APP/.env")"
