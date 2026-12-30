#!/usr/bin/env bash
# Lyra end-to-end test: builds a synthetic music library, starts the container
# with production-like hardening, and exercises the API via scripts/e2e.py.
#
# Usage (from the project root):
#   sudo bash scripts/e2e.sh
# Environment:
#   IMAGE=lyra:1.2.0  PORT=18686  TLSPORT=18443  WORK=/tmp/lyra-e2e  KEEP=1 (keep container)  BIND=0.0.0.0 (expose)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="${WORK:-/tmp/lyra-e2e}"
IMAGE="${IMAGE:-lyra:1.2.0}"
PORT="${PORT:-18686}"
TLSPORT="${TLSPORT:-18443}"
NAME="${NAME:-lyra-e2e}"
DOCKER="${DOCKER:-docker}"
MUSIC="$WORK/music"
MUSIC2="$WORK/music2"
DATA="$WORK/data"
FF="ffmpeg -nostdin -hide_banner -loglevel error -y"

say() { printf '\n\033[1;36m▸ %s\033[0m\n' "$*"; }

say "Generating fixture library in $WORK"
rm -rf "$WORK"
mkdir -p "$MUSIC/周杰伦 - 范特西/@eaDir" "$MUSIC/久石让 - 原声精选/Disc 2" "$MUSIC/Loose Tracks" "$MUSIC/.hidden" "$MUSIC/@eaDir" "$DATA"
mkdir -p "$MUSIC2/Beyond - 海阔天空" "$MUSIC2/陈奕迅 - U87"

gen_gradient() { # out width height color0 color1
  $FF -f lavfi -i "gradients=s=$2x$3:c0=$4:c1=$5:nb_colors=2" -frames:v 1 -q:v 3 "$1" 2>/dev/null \
    || $FF -f lavfi -i "testsrc2=s=$2x$3" -frames:v 1 -q:v 3 "$1"
}
gen_gradient "$MUSIC/cover.jpg" 640 640 0xE8552F 0xFF9478
gen_gradient "$MUSIC/周杰伦 - 范特西/cover.jpg" 600 600 0x1D1D1F 0xE8552F
gen_gradient "$MUSIC/久石让 - 原声精选/folder.png" 600 600 0x1F3A5F 0x7FB3D5

# --- Album 1: MP3 (embedded cover) / FLAC (embedded cover + .lrc) / M4A AAC (+ .txt) ---
$FF -f lavfi -i "sine=frequency=330:duration=8" -i "$MUSIC/周杰伦 - 范特西/cover.jpg" \
  -map 0:a -map 1:v -c:a libmp3lame -b:a 192k -ar 44100 -ac 2 -c:v copy -disposition:v attached_pic -id3v2_version 3 \
  -metadata title="爱在西元前" -metadata artist="周杰伦" -metadata album="范特西" -metadata album_artist="周杰伦" \
  -metadata genre="流行" -metadata date="2001" -metadata track="1" \
  "$MUSIC/周杰伦 - 范特西/01 爱在西元前.mp3"

$FF -f lavfi -i "sine=frequency=392:duration=9" -i "$MUSIC/周杰伦 - 范特西/cover.jpg" \
  -map 0:a -map 1:v -c:a flac -sample_fmt s16 -ar 44100 -ac 2 -c:v copy -disposition:v attached_pic \
  -metadata title="简单爱" -metadata artist="周杰伦" -metadata album="范特西" -metadata album_artist="周杰伦" \
  -metadata genre="流行" -metadata date="2001" -metadata track="2" \
  "$MUSIC/周杰伦 - 范特西/02 简单爱.flac"

$FF -f lavfi -i "sine=frequency=440:duration=7" -c:a aac -b:a 192k -ar 44100 -ac 2 -movflags +faststart \
  -metadata title="双截棍" -metadata artist="周杰伦" -metadata album="范特西" -metadata album_artist="周杰伦" \
  -metadata genre="流行" -metadata date="2001" -metadata track="3" \
  "$MUSIC/周杰伦 - 范特西/03 双截棍.m4a"

cat > "$MUSIC/周杰伦 - 范特西/02 简单爱.lrc" <<'EOF'
[ti:简单爱]
[ar:周杰伦]
[00:00.00]说不上为什么
[00:02.50]我变得很主动
[00:05.00]若爱上一个人
[00:07.50]什么都会值得去做
EOF

cat > "$MUSIC/周杰伦 - 范特西/03 双截棍.txt" <<'EOF'
岩烧店的烟味弥漫
隔壁是国术馆
店里面的妈妈桑
茶道有三段
EOF

# --- Album 2: WAV + OGG in the folder, ALAC / WMA / AIFF in a nested folder ---
$FF -f lavfi -i "sine=frequency=262:duration=6" -c:a pcm_s16le -ar 44100 -ac 2 \
  -metadata title="夏天" -metadata artist="久石让" -metadata album="Summer" -metadata album_artist="久石让" \
  -metadata genre="原声" -metadata date="1999" -metadata track="1" \
  "$MUSIC/久石让 - 原声精选/01 夏天.wav"

$FF -f lavfi -i "sine=frequency=294:duration=6" -c:a libvorbis -q:a 5 -ar 44100 -ac 2 \
  -metadata title="那年夏天" -metadata artist="久石让" -metadata album="Summer" -metadata album_artist="久石让" \
  -metadata genre="原声" -metadata date="1999" -metadata track="2" \
  "$MUSIC/久石让 - 原声精选/02 那年夏天.ogg"

$FF -f lavfi -i "sine=frequency=523:duration=5" -c:a alac -sample_fmt s16p -ar 44100 -ac 2 -movflags +faststart \
  -metadata title="千与千寻" -metadata artist="久石让" -metadata album="Spirited Away" -metadata album_artist="久石让" \
  -metadata genre="原声" -metadata date="2001" -metadata track="1" \
  "$MUSIC/久石让 - 原声精选/Disc 2/01 千与千寻.m4a"

$FF -f lavfi -i "sine=frequency=349:duration=5" -c:a wmav2 -b:a 192k -ar 44100 -ac 2 \
  -metadata title="龙猫" -metadata artist="久石让" -metadata album="My Neighbor Totoro" -metadata album_artist="久石让" \
  -metadata genre="原声" -metadata date="1988" -metadata track="2" \
  "$MUSIC/久石让 - 原声精选/Disc 2/02 龙猫.wma"

$FF -f lavfi -i "sine=frequency=440:duration=4" -c:a pcm_s16be -ar 44100 -ac 2 -write_id3v2 1 \
  -metadata title="风之甬道" -metadata artist="久石让" -metadata album="My Neighbor Totoro" -metadata album_artist="久石让" \
  -metadata genre="原声" -metadata date="1988" -metadata track="3" \
  "$MUSIC/久石让 - 原声精选/Disc 2/03 风之甬道.aiff"

# --- Loose tracks: untagged MP3 (fallbacks) + Opus ---
$FF -f lavfi -i "sine=frequency=220:duration=4" -c:a libmp3lame -b:a 128k -ar 44100 -ac 2 \
  "$MUSIC/Loose Tracks/01 无标签.mp3"

$FF -f lavfi -i "sine=frequency=494:duration=5" -c:a libopus -b:a 96k -ar 48000 -ac 2 \
  -metadata title="远方的寂静" -metadata artist="林海" -metadata album="远方的寂静" \
  -metadata genre="新世纪" -metadata date="2003" -metadata track="2" \
  "$MUSIC/Loose Tracks/02 远方的寂静.opus"

# --- Decoys that MUST be skipped (hidden dirs, NAS metadata dirs, non-audio files) ---
cp "$MUSIC/Loose Tracks/01 无标签.mp3" "$MUSIC/.hidden/hidden.mp3"
cp "$MUSIC/Loose Tracks/01 无标签.mp3" "$MUSIC/@eaDir/thumb.mp3"
cp "$MUSIC/Loose Tracks/01 无标签.mp3" "$MUSIC/周杰伦 - 范特西/@eaDir/thumb.mp3"
echo "not a song" > "$MUSIC/notes.txt"

# --- Second music directory (mounted at /music2): used by the multi-root tests ---
gen_gradient "$MUSIC2/Beyond - 海阔天空/cover.jpg" 600 600 0x101820 0x3A6EA5
$FF -f lavfi -i "sine=frequency=440:duration=6" -c:a flac -sample_fmt s16 -ar 44100 -ac 2 \
  -metadata title="海阔天空" -metadata artist="Beyond" -metadata album="海阔天空" -metadata album_artist="Beyond" \
  -metadata genre="摇滚" -metadata date="1993" -metadata track="1" \
  "$MUSIC2/Beyond - 海阔天空/01 海阔天空.flac"
$FF -f lavfi -i "sine=frequency=523:duration=5" -c:a libmp3lame -b:a 192k -ar 44100 -ac 2 -id3v2_version 3 \
  -metadata title="浮夸" -metadata artist="陈奕迅" -metadata album="U87" -metadata album_artist="陈奕迅" \
  -metadata genre="流行" -metadata date="2005" -metadata track="1" \
  "$MUSIC2/陈奕迅 - U87/01 浮夸.mp3"

echo "  audio files: $(find "$MUSIC" "$MUSIC2" -type f \( -name '*.mp3' -o -name '*.flac' -o -name '*.m4a' -o -name '*.wav' -o -name '*.ogg' -o -name '*.opus' -o -name '*.wma' -o -name '*.aiff' \) | wc -l) (12 real + 3 decoys)"

say "Starting container $NAME from $IMAGE"
$DOCKER rm -f "$NAME" >/dev/null 2>&1 || true
$DOCKER run -d --name "$NAME" \
  -p "${BIND:-127.0.0.1}:${PORT}:8080" \
  -p "${BIND:-127.0.0.1}:${TLSPORT}:8443" \
  -v "$MUSIC:/music:ro" \
  -v "$MUSIC2:/music2:ro" \
  -v "$DATA:/data" \
  --read-only \
  --tmpfs /tmp:rw,size=32m,mode=1777 \
  --cap-drop ALL \
  --cap-add CHOWN --cap-add SETUID --cap-add SETGID --cap-add DAC_OVERRIDE --cap-add FOWNER \
  --security-opt no-new-privileges:true \
  --memory 384m --memory-swap 384m --cpus 1.5 --pids-limit 256 \
  "$IMAGE" >/dev/null

cleanup() {
  if [ "${KEEP:-0}" = "1" ]; then
    echo "  (container $NAME kept running on http://127.0.0.1:${PORT} and https://127.0.0.1:${TLSPORT})"
  else
    $DOCKER rm -f "$NAME" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

for _ in $(seq 1 80); do
  if curl -fsS "http://127.0.0.1:${PORT}/api/health" >/dev/null 2>&1; then break; fi
  if [ "$($DOCKER inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null || echo false)" != "true" ]; then
    echo "Container exited during startup:"; $DOCKER logs "$NAME" || true; exit 1
  fi
  sleep 0.5
done
curl -fsS "http://127.0.0.1:${PORT}/api/health" >/dev/null || { echo "health check failed"; $DOCKER logs "$NAME"; exit 1; }

say "Process table inside container (should run as uid 1000 / lyra)"
$DOCKER top "$NAME" -o pid,user,comm 2>/dev/null || $DOCKER top "$NAME" || true

say "Running API test suite"
set +e
python3 "$ROOT/scripts/e2e.py" --base "http://127.0.0.1:${PORT}" --tls-port "$TLSPORT" --music-dir "$MUSIC" --music2-dir "$MUSIC2" --data-dir "$DATA"
RC=$?
set -e

if [ "$RC" -ne 0 ]; then
  echo
  echo "--- last 40 log lines from container ---"
  $DOCKER logs --tail 40 "$NAME" || true
fi

say "Footprint"
$DOCKER stats --no-stream --format '  container: {{.Name}}  cpu={{.CPUPerc}}  mem={{.MemUsage}} ({{.MemPerc}})' "$NAME" || true
$DOCKER images --format '  image: {{.Repository}}:{{.Tag}}  size={{.Size}}' "$IMAGE" || true
echo "  data dir: $(du -sh "$DATA" 2>/dev/null | cut -f1 || echo '?')  (db + covers + transcode cache + hot cache on SSD)"
echo "  hot cache: $(du -sh "$DATA/hotcache" 2>/dev/null | cut -f1 || echo '?')   transcode cache: $(du -sh "$DATA/transcodes" 2>/dev/null | cut -f1 || echo '?')"

exit "$RC"
