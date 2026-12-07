# Earshot receiver — server install

The receiver is a single Python file (standard library only) run in a locked-down
Docker container. It listens on `127.0.0.1` only; a reverse proxy in front of it
handles HTTPS. These steps use Caddy, but any proxy that can forward to a local
port works. Replace `earshot.example.com` with your own hostname throughout.
Run as root (`sudo -i`).

## 1. DNS name

Point an `A` (and, if you have IPv6, `AAAA`) record for `earshot.example.com`
at your server, and wait until it resolves:

```bash
dig +short earshot.example.com
```

## 2. The container

Copy this `server/` folder to the server (for example with `scp -r server
user@your-server:earshot-server`), then:

```bash
mkdir -p /srv/earshot && cp ~/earshot-server/* /srv/earshot/
cd /srv/earshot
install -d -o 10001 -g 10001 -m 750 data          # the container runs as uid 10001
printf 'EARSHOT_TOKEN=%s\n' "$(openssl rand -hex 32)" > .env && chmod 600 .env
docker compose up -d --build
docker compose ps                                  # healthy after a minute
ss -tlnp | grep 8202                               # must show 127.0.0.1:8202, never 0.0.0.0
```

Keep the token (`cat .env`) in a password manager; you type it into the app once.
Never commit `.env`.

## 3. Reverse proxy (Caddy)

```caddyfile
earshot.example.com {
	request_body {
		max_size 200MB
	}
	reverse_proxy 127.0.0.1:8202
}
```

Add that to your Caddy configuration, then `caddy validate` and reload. Caddy
fetches the TLS certificate itself. Only ports 80 and 443 need to be open.

## 4. Check

```bash
T=$(sed -n 's/^EARSHOT_TOKEN=//p' /srv/earshot/.env)
curl -s -H "Authorization: Bearer $T" https://earshot.example.com/health; echo   # {"ok": true, ...}
curl -s -o /dev/null -w '%{http_code}\n' https://earshot.example.com/health      # 401 without the token
curl -m5 -s http://<server-public-ip>:8202/health || echo "not exposed directly (good)"
```

## Where audio lands

`data/inbox/YYYY-MM-DD/pendant_*.ogg` and `phone_*.ogg`, one file per chunk
(five minutes by default, shorter when the pendant drops), named by UTC start
time. `data/received.jsonl` logs every arrival, so a monitor can alert when no
audio has arrived for a while.

Pendant audio is about 30 MB per hour, so a full day is around 0.5 GB. Nothing
deletes it yet: retention belongs with the transcription step, which should
delete or compress audio once it has a transcript.
