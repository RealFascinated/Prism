# Frontend benchmarks

Repeatable browser measurements of the production frontend build: page loads, Core Web Vitals, network waterfall, main thread, single-point heap/DOM/listener counts, GPU, scroll/hover/resize smoothness, SPA navigation and a Lighthouse cross-check. Headless Chromium over CDP (`puppeteer-core`), no app code is touched. Results of the last baseline are in [RESULTS.md](RESULTS.md).

## What it needs

- The isolated bench stack (`prism-bench`, see `../README.md`) with the backend on `:18080` and data from `../scripts/seed.sh`. When the docker bridge cannot create veth pairs, use the host-networked variant of the same stack: `docker compose -f compose.host.yml up -d` (same project name, volumes and ports).
- The production build: `cd ../../frontend && bun install --frozen-lockfile && bun run build`.
- `bun install` in this directory (puppeteer-core, lighthouse, source-map-explorer), Chromium at `/usr/bin/chromium` (`CHROMIUM=` overrides), `node` 22+.

Scratch data lives in `/mnt/data/liam/claude/temp/bench-fe` (`BENCH_DIR`, holds `seed.json`), results in `/mnt/data/liam/claude/temp/frontend-bench` (`BENCH_OUT`).

## Run it

```sh
cd benchmarks
BENCH_DIR=/mnt/data/liam/claude/temp/bench-fe scripts/seed.sh --small 100k --medium 1M --large 5M
cd frontend
BENCH_DIR=/mnt/data/liam/claude/temp/bench-fe bun seed-dashboards.ts   # 30 d of metrics, 47-panel dashboard "Heavy", "Heavy refresh 10s", 8 small dashboards
# copy the printed ids into lib/ids.json (heavyId, refreshId, smallId)
./stack.sh                      # bun server.ts (:4001) behind an HTTP/2 + brotli edge proxy (https://127.0.0.1:4443)
./variant.sh map                # minified build with source maps on :4444 (CPU profile attribution)
./variant.sh unmin              # unminified build on :4445 (React component names for render counts)
./run-profile.sh desktop 3      # everything for one profile: loads, interactions, traces, coverage, CPU profile
./run-profile.sh mobile 3
./run-profile.sh slow 3
```

Single scenarios:

```sh
node run-load.mjs --profile slow --pages dashboard,login --runs 3             # cold (empty cache) + warm (same context) loads
node run-interact.mjs --profile desktop --steps scroll,hover,resize --runs 3  # --trace adds a Chrome trace per step, --gpu hardware runs headed on the real GPU
BENCH_BASE_URL=https://127.0.0.1:4443 node run-window-resize.mjs --throttle 4 --runs 3                       # window drag 1440 -> 900 -> 1440 in 60 steps: main-thread busy time, long tasks, time to repaint (--cpu-profile <assets dir of variant.sh map> adds a CPU profile)
node run-interact.mjs --profile desktop --react --runs 1                      # with BENCH_BASE_URL=https://127.0.0.1:4445: React renders per component
node run-deep.mjs --profile desktop --kind trace|cpu|coverage --pages dashboard,login
node run-lighthouse.mjs --runs 3                                              # desktop, mobile (1.6 Mbps/150 ms/4x) and slow (400 kbps/400 ms/6x)
node analyze-bundles.mjs                                                      # per-file raw/gzip/brotli, per-package chunk composition
node report.mjs                                                               # tables.md from the raw summaries
```

## Profiles

| Name | Viewport | CPU | Network |
|---|---|---|---|
| `desktop` | 1440x900, DPR 1 | none | none |
| `mobile` | 390x844, DPR 2, touch, mobile UA | 4x | 1.6 Mbps down / 750 kbps up, 150 ms RTT |
| `slow` | 390x844, DPR 2, touch, mobile UA | 6x | 400 kbps, 400 ms RTT |

## Files

- `lib/`: `config.mjs` (profiles, paths), `browser.mjs` (launch, login, CDP network recorder, tab setup), `instrument.mjs` (in-page observers injected before the app runs: paint, LCP, layout shift, long tasks, event timing, ResizeObserver cost, canvas redraws, optional React commit counter), `analyze.mjs` (waterfall, TTI/TBT, trace analysis), `load.mjs`, `interact.mjs`, `profile.mjs` (CPU profile to source files via source maps).
- `serve.mjs` / `stack.sh`: stand-in for the production edge (Traefik + Cloudflare): HTTP/2, brotli, `/api` routed to the backend. The frontend server's own headers pass through unchanged.
- `compose.host.yml`, `clickhouse-ports.xml`: host-networked bench stack for machines where docker bridges do not work.
- `seed-dashboards.ts`: the heavy dashboard and metrics data on top of `../scripts/seed.sh`.

## Method notes

- Cold = new browser context (empty HTTP cache), warm = a second load in the same context. Every run uses a fresh context; runs are sequential.
- TBT/TTI: long tasks (>50 ms) from the page after FCP; TTI is the first 5 s window without long tasks and with at most two requests in flight, so each load is observed for 5.6 s after the network goes quiet.
- Heap numbers come from `Performance.getMetrics` after two forced GCs (`HeapProfiler.collectGarbage`).
- CPU % is Chrome's per-process CPU time (`SystemInfo.getProcessInfo`) divided by wall time, summed per process type.
- GPU: default headless Chromium uses software compositing (SwiftShader); `--gpu hardware` runs headed with ANGLE on the real GPU and needs a display.
