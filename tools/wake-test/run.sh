#!/usr/bin/env bash
# Runs the app's wake-phrase detector on a computer (Linux or macOS, JDK 17+).
# Usage: run.sh <model folder> <threshold|raw> <file.pcm>...   (16 kHz mono s16le)
# The models come from openWakeWord's v0.5.1 release and aren't in this repository:
# hey_jarvis_v0.1.onnx is licensed CC BY-NC-SA 4.0, for non-commercial use.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
src="$here/../../app/src/main/java/com/stevejc/earshot"
work=${WORK:-$(mktemp -d)}; mkdir -p "$work"
jar="$work/onnxruntime.jar"
[ -f "$jar" ] || curl -sSfLo "$jar" https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime/1.32.0/onnxruntime-1.32.0.jar
javac -cp "$jar" -d "$work/classes" "$src/WakeDetector.java" "$src/WakeStream.java" "$src/CommandCapture.java" "$here/WakeTest.java"
java -cp "$jar:$work/classes" WakeTest "$@"
