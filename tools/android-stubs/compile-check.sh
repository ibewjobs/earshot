#!/usr/bin/env bash
# Compiles the app against minimal stand-ins for the Android classes it uses.
# Catches typos and type errors without the Android SDK; it does not prove the
# stand-ins match Android exactly. Output: $1/out (stubs) and $1/appout (app).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
work=${1:-$(mktemp -d)}
rm -rf "$work/out" "$work/appout"; mkdir -p "$work/out" "$work/appout"
javac -nowarn -d "$work/out" $(find "$here/android" "$here/com" "$here/ai" -name '*.java')
javac -Xlint:all,-deprecation -cp "$work/out" -d "$work/appout" $(find "$here/../../app/src/main/java" -name '*.java')
echo "app compiles against the stand-ins ($(find "$work/appout" -name '*.class' | wc -l) classes) -> $work"
