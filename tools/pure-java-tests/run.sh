#!/usr/bin/env bash
# Compiles the Android-free classes with plain javac and runs the tests, then
# checks the Ogg output with ffmpeg. Needs a JDK 17+ and ffmpeg with libopus.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
src="$here/../../app/src/main/java/com/stevejc/earshot"
work=${1:-$(mktemp -d)}
rm -rf "$work/classes" "$work/out"; mkdir -p "$work/classes" "$work/out"

ffmpeg -hide_banner -loglevel error -y -f lavfi -i "sine=frequency=440:duration=12" \
  -ac 1 -ar 16000 -c:a libopus -b:a 64k -vbr off -frame_duration 10 -application voip "$work/src.opus"
python3 "$here/extract_packets.py" "$work/src.opus" "$work/packets.bin"

javac -d "$work/classes" "$src/OmiFrameAssembler.java" "$src/OpusToc.java" "$src/OggOpusWriter.java" \
  "$src/WavWriter.java" "$src/ChunkStore.java" "$src/PendantRecorder.java" \
  "$src/ServerAddress.java" "$src/UploadWatch.java" \
  "$src/CommandCapture.java" "$src/Downsampler.java" "$here/TestMain.java"
java -cp "$work/classes" TestMain "$work/packets.bin" "$work/out"

# The Ogg we wrote must decode to the same audio ffmpeg encoded.
ffmpeg -hide_banner -loglevel error -y -i "$work/src.opus" -f s16le -ar 48000 "$work/a.raw"
ffmpeg -hide_banner -loglevel error -y -i "$work/out/roundtrip.ogg" -f s16le -ar 48000 "$work/b.raw"
python3 "$here/compare_pcm.py" "$work/a.raw" "$work/b.raw"
for f in "$work"/out/store/outbox/*; do
  ffprobe -v error -show_entries format=duration -of csv=p=0 "$f" | xargs printf '%s  %s\n' "$(basename "$f")"
done
