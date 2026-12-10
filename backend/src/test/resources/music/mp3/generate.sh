#!/bin/sh
# NSU-89 MP3 test fixture generator. Runs inside a throwaway alpine container with ffmpeg and lame.
set -eu
apk add --no-cache ffmpeg lame >/dev/null
cd /out
: > manifest.tsv
# name rate channels samples lame-options
make() {
  name=$1; rate=$2; ch=$3; samples=$4; shift 4
  layout=stereo; mode=j
  if [ "$ch" = 1 ]; then layout=mono; mode=m; fi
  ffmpeg -nostdin -hide_banner -loglevel error -y -f lavfi -i "anullsrc=r=$rate:cl=$layout" -af "atrim=end_sample=$samples" -c:a pcm_s16le in.wav
  khz=$(awk -v r="$rate" 'BEGIN { print r / 1000 }')
  lame --quiet -m $mode --resample "$khz" "$@" in.wav "$name.mp3"
  bytes=$(ffmpeg -nostdin -hide_banner -loglevel error -i "$name.mp3" -f s16le -c:a pcm_s16le - | wc -c)
  decoded=$((bytes / (2 * ch)))
  printf '%s\t%s\t%s\t%s\t%s\n' "$name" "$rate" "$samples" "$decoded" "$*" >> manifest.tsv
  gzip -9 -n -f "$name.mp3"
}
# 64kbps: 이보다 낮으면 프레임이 작아 LAME이 Info 머리말을 쓰지 않는다.
for sec in 56 60; do
  make mpeg1-mono-${sec}s 44100 1 $((44100 * sec)) -b 64
  make mpeg1-stereo-${sec}s 44100 2 $((44100 * sec)) -b 64
  make mpeg2-mono-${sec}s 22050 1 $((22050 * sec)) -b 64
  make mpeg2-stereo-${sec}s 22050 2 $((22050 * sec)) -b 64
done
make mpeg1-stereo-crc-60s 44100 2 $((44100 * 60)) -b 64 -p
make mpeg1-stereo-over-60s 44100 2 $((44100 * 60 + 1152)) -b 64
make mpeg1-cbr 44100 2 100000 -b 128
make mpeg1-vbr 44100 2 100000 -V 4
make mpeg2-cbr 22050 2 50000 -b 64
make mpeg2-vbr 22050 2 50000 -V 4
make mpeg25-cbr 11025 1 30000 -b 32
make mpeg25-vbr 11025 1 30000 -V 4
rm in.wav
lame --version | head -1
ffmpeg -version | head -1
