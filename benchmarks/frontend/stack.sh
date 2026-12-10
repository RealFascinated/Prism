#!/usr/bin/env bash
# Starts (or restarts) the frontend production server (:4001, `bun server.ts` as in the Dockerfile) and the HTTP/2 edge
# proxy (https://localhost:4443) against the bench backend (:18080). Usage: stack.sh [compress|raw]
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
scratch="${BENCH_DIR:-/mnt/data/liam/claude/temp/bench-fe}"
out="${BENCH_OUT:-/mnt/data/liam/claude/temp/frontend-bench}"
mkdir -p "$out" "$scratch/cert"
if [ ! -f "$scratch/cert/key.pem" ]; then
	openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj /CN=localhost -addext "subjectAltName=DNS:localhost,IP:127.0.0.1" \
		-keyout "$scratch/cert/key.pem" -out "$scratch/cert/cert.pem" 2>/dev/null
fi
for pidfile in "$scratch/frontend.pid" "$scratch/proxy.pid"; do
	if [ -f "$pidfile" ]; then
		kill "$(cat "$pidfile")" 2>/dev/null || true
	fi
done
sleep 1
cd "$here/../../frontend"
PRISM_API_URL=http://127.0.0.1:18080 PORT=4001 NODE_ENV=production setsid nohup bun server.ts > "$out/frontend.log" 2>&1 < /dev/null &
echo $! > "$scratch/frontend.pid"
COMPRESS=$([ "${1:-compress}" = compress ] && echo 1 || echo 0) CERT_DIR="$scratch/cert" setsid nohup node "$here/serve.mjs" > "$out/proxy.log" 2>&1 < /dev/null &
echo $! > "$scratch/proxy.pid"
for _ in $(seq 30); do curl -fsSk https://127.0.0.1:4443/healthz >/dev/null 2>&1 && break; sleep 1; done
curl -fsSk https://127.0.0.1:4443/healthz && echo " stack up (${1:-compress})"
