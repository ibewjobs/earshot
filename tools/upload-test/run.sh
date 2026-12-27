#!/usr/bin/env bash
# Runs the app's real Uploader against receiver.py on this machine.
# Usage: run.sh file.ogg   (any Ogg file; e.g. tools/pure-java-tests output)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
OGG=${1:?usage: run.sh file.ogg}
work=$(mktemp -d)
"$here/../android-stubs/compile-check.sh" "$work"
data=$(mktemp -d); token=$(openssl rand -hex 32)
EARSHOT_TOKEN=$token DATA_DIR=$data PORT=18202 python3 "$here/../../server/receiver.py" >/dev/null 2>&1 &
pid=$!; trap 'kill $pid' EXIT; sleep 1
javac -nowarn -cp "$work/out:$work/appout" -d "$work/uptest" "$here/UploadTest.java"
java -cp "$work/out:$work/appout:$work/uptest" com.stevejc.earshot.UploadTest http://127.0.0.1:18202 "$token" "$OGG" "$data"
