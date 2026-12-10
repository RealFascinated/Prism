#!/usr/bin/env bash
# Builds an analysis variant of the frontend into the scratch dir and serves it behind its own edge proxy.
#   variant.sh map     source maps, minified like production (CPU profile attribution, bundle composition)  -> https://127.0.0.1:4444
#   variant.sh unmin   unminified with source maps (readable component names for React render counts)       -> https://127.0.0.1:4445
# The app source is never modified; vite regenerates src/routeTree.gen.ts, which is restored afterwards.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
scratch="${BENCH_DIR:-/mnt/data/liam/claude/temp/bench-fe}"
name="$1"
case "$name" in
	map) flags="--sourcemap"; proxy_port=4444; app_port=4002 ;;
	unmin) flags="--sourcemap --minify false"; proxy_port=4445; app_port=4003 ;;
	*) echo "unknown variant $name" >&2; exit 1 ;;
esac
app="$scratch/app-$name"
rm -rf "$app" && mkdir -p "$app"
(cd "$here/../../frontend" && bunx vite build $flags --outDir "$app/dist" >"$scratch/build-$name.log" 2>&1 && git checkout src/routeTree.gen.ts)
ln -s "$here/../../frontend/node_modules" "$app/node_modules"
cp "$here/../../frontend/server.ts" "$here/../../frontend/package.json" "$app/"
if [ -f "$scratch/$name.pid" ]; then kill "$(cat "$scratch/$name.pid")" 2>/dev/null || true; fi
if [ -f "$scratch/$name-proxy.pid" ]; then kill "$(cat "$scratch/$name-proxy.pid")" 2>/dev/null || true; fi
cd "$app"
PRISM_API_URL=http://127.0.0.1:18080 PORT=$app_port NODE_ENV=production setsid nohup bun server.ts >"$scratch/$name.log" 2>&1 </dev/null &
echo $! >"$scratch/$name.pid"
FRONTEND_URL=http://127.0.0.1:$app_port PORT=$proxy_port CERT_DIR="$scratch/cert" setsid nohup node "$here/serve.mjs" >"$scratch/$name-proxy.log" 2>&1 </dev/null &
echo $! >"$scratch/$name-proxy.pid"
sleep 2
curl -fsSk "https://127.0.0.1:$proxy_port/healthz" && echo " variant $name up on $proxy_port"
