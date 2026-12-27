"""Earshot receiver: accepts audio chunks uploaded by the phone app.

Python standard library only. Runs behind Caddy, which handles HTTPS.

POST /upload   body = one chunk file, headers:
                 Authorization: Bearer <token>
                 X-Filename: pendant_20261129T160502Z.ogg (or phone_..., .wav)
                 X-Sha256: hex digest of the body
               Saves to $DATA_DIR/inbox/YYYY-MM-DD/<name> and answers with the
               digest it computed; the phone deletes its copy only on a match.
               Uploading the same file twice is harmless.
GET  /health   token required; returns counts for monitoring.

Settings come from the environment: EARSHOT_TOKEN (required), DATA_DIR
(default /data), PORT (default 8000), MAX_MB (default 200).
"""

import hashlib
import hmac
import json
import os
import re
import sys
import tempfile
import time
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TOKEN = os.environ.get("EARSHOT_TOKEN", "")
DATA_DIR = os.environ.get("DATA_DIR", "/data")
PORT = int(os.environ.get("PORT", "8000"))
MAX_BYTES = int(os.environ.get("MAX_MB", "200")) * 1024 * 1024

NAME_RE = re.compile(r"^(pendant|phone|jarvis|ask)_(\d{8})T(\d{6})Z(-\d{1,4})?\.(ogg|wav)$")
WAKE_RE = re.compile(r"^/wake/(list|[a-z0-9_]{1,40}\.onnx)$")  # wake-phrase model files, read only
SHA_RE = re.compile(r"^[0-9a-f]{64}$")
INBOX = os.path.join(DATA_DIR, "inbox")
INCOMING = os.path.join(DATA_DIR, "incoming")
LOG = os.path.join(DATA_DIR, "received.jsonl")


def log(msg):
    print(f"{datetime.now(timezone.utc).isoformat(timespec='seconds')} {msg}", flush=True)


def file_sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 16), b""):
            h.update(block)
    return h.hexdigest()


class Handler(BaseHTTPRequestHandler):
    server_version = "earshot"
    sys_version = ""

    def log_message(self, fmt, *args):  # quieter default logging
        log(f"{self.headers.get('X-Forwarded-For', self.client_address[0])} {fmt % args}")

    def reply(self, code, payload):
        body = json.dumps(payload).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def authorized(self):
        got = self.headers.get("Authorization", "")
        want = f"Bearer {TOKEN}"
        return bool(TOKEN) and hmac.compare_digest(got.encode(), want.encode())

    def send_wake_file(self, name):
        try:
            with open(os.path.join(DATA_DIR, "wake", name), "rb") as f:
                body = f.read()
        except OSError:
            return self.reply(404, {"ok": False})
        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        m = WAKE_RE.match(self.path)
        if m:
            return self.send_wake_file(m.group(1)) if self.authorized() else self.reply(401, {"ok": False, "error": "bad token"})
        if self.path.rstrip("/") != "/health":
            return self.reply(404, {"ok": False})
        if not self.authorized():
            return self.reply(401, {"ok": False, "error": "bad token"})
        today = datetime.now(timezone.utc).strftime("%Y-%m-%d")
        day_dir = os.path.join(INBOX, today)
        count = len(os.listdir(day_dir)) if os.path.isdir(day_dir) else 0
        last = None
        if os.path.exists(LOG):
            last = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(os.path.getmtime(LOG)))
        self.reply(200, {"ok": True, "files_today_utc": count, "last_upload_utc": last})

    def do_POST(self):
        if self.path.rstrip("/") != "/upload":
            return self.reply(404, {"ok": False})
        if not self.authorized():
            return self.reply(401, {"ok": False, "error": "bad token"})

        name = self.headers.get("X-Filename", "")
        claimed = self.headers.get("X-Sha256", "").lower()
        m = NAME_RE.match(name)
        if not m or not SHA_RE.match(claimed):
            return self.reply(400, {"ok": False, "error": "bad filename or checksum header"})
        try:
            length = int(self.headers.get("Content-Length", ""))
        except ValueError:
            return self.reply(411, {"ok": False, "error": "length required"})
        if length <= 0 or length > MAX_BYTES:
            return self.reply(413, {"ok": False, "error": "size out of range"})

        os.makedirs(INCOMING, exist_ok=True)
        fd, tmp = tempfile.mkstemp(dir=INCOMING, prefix=".up-")
        h = hashlib.sha256()
        remaining = length
        try:
            with os.fdopen(fd, "wb") as out:
                while remaining > 0:
                    block = self.rfile.read(min(1 << 16, remaining))
                    if not block:
                        raise ConnectionError("client sent less than Content-Length")
                    h.update(block)
                    out.write(block)
                    remaining -= len(block)
                out.flush()
                os.fsync(out.fileno())
        except (ConnectionError, OSError) as e:
            os.unlink(tmp)
            log(f"upload of {name} failed: {e}")
            return  # connection is gone; the phone will retry

        digest = h.hexdigest()
        if digest != claimed:
            os.unlink(tmp)
            return self.reply(400, {"ok": False, "error": "checksum mismatch", "sha256": digest})

        day = f"{m.group(2)[:4]}-{m.group(2)[4:6]}-{m.group(2)[6:]}"
        day_dir = os.path.join(INBOX, day)
        os.makedirs(day_dir, exist_ok=True)
        dest = os.path.join(day_dir, name)
        if os.path.exists(dest):
            if file_sha256(dest) == digest:
                os.unlink(tmp)  # same file sent again (the phone missed our reply)
                return self.reply(200, {"ok": True, "sha256": digest, "duplicate": True})
            base, ext = os.path.splitext(name)
            n = 1
            while os.path.exists(os.path.join(day_dir, f"{base}-dup{n}{ext}")):
                n += 1
            dest = os.path.join(day_dir, f"{base}-dup{n}{ext}")
        os.chmod(tmp, 0o640)
        os.replace(tmp, dest)

        rel = os.path.relpath(dest, DATA_DIR)
        with open(LOG, "a") as f:
            f.write(json.dumps({
                "received_utc": datetime.now(timezone.utc).isoformat(timespec="seconds"),
                "path": rel, "bytes": length, "sha256": digest,
            }) + "\n")
        log(f"saved {rel} ({length} bytes)")
        self.reply(201, {"ok": True, "sha256": digest, "path": rel})


def main():
    if len(TOKEN) < 32:
        sys.exit("EARSHOT_TOKEN must be set to at least 32 characters (openssl rand -hex 32)")
    os.makedirs(INBOX, exist_ok=True)
    os.makedirs(INCOMING, exist_ok=True)
    # Leftovers from uploads interrupted by a restart.
    for leftover in os.listdir(INCOMING):
        if leftover.startswith(".up-"):
            os.unlink(os.path.join(INCOMING, leftover))
    server = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    server.daemon_threads = True
    log(f"earshot receiver listening on {PORT}, saving to {INBOX}")
    server.serve_forever()


if __name__ == "__main__":
    main()
