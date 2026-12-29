# Benchmarks

An isolated stack for load and query benchmarks. It never touches the dev stack: own compose project (`prism-bench`), own named volumes, own host ports, own backend port.

## Ports

| Service | Address |
| --- | --- |
| Backend (jar, profile `bench`) | http://127.0.0.1:18080 (health: `/actuator/health`) |
| Postgres | 127.0.0.1:25432, database/user/password `prism` |
| ClickHouse | http://127.0.0.1:28123 (native 29000), database/user/password `prism` |
| Dragonfly | 127.0.0.1:26379, password `prism` |
| Mailpit | SMTP 21025, UI http://127.0.0.1:28025 |
| S3 (RustFS) | http://127.0.0.1:29100, bucket `prism-bench` |

## Commands

```sh
benchmarks/scripts/up.sh            # compose up --wait, bootJar, start the jar, wait for health
benchmarks/scripts/seed.sh          # org, 3 projects, API keys, synthetic events (small 100k, medium 1M, large 10M)
benchmarks/scripts/seed.sh --medium 5M --large 50M --reset
benchmarks/scripts/seed.sh --huge   # 100M rows into the large project (long and large on disk)
benchmarks/scripts/down.sh          # stop jar and containers, data is kept
benchmarks/scripts/down.sh --wipe   # also deletes the prism-bench volumes (bench data only)
benchmarks/scripts/seed.sh --restore-seed   # restore the "seeded" snapshot, or seed and save it when none matches
benchmarks/scripts/check.sh --label <build> # the standard quick check: restore, query quick, ingest quick
benchmarks/scripts/snapshot.sh save <name>  # archive the prism-bench Postgres and ClickHouse volumes
benchmarks/scripts/snapshot.sh restore <name>
```

### Snapshots

`snapshot.sh` stops the backend, Postgres and ClickHouse, archives their named volumes (`prism-bench_postgres-data`, `prism-bench_clickhouse-data`) with a throwaway container of each service's own image, and starts the stack again. Snapshots live in `$BENCH_DIR/snapshots/<name>/` with the `seed.json` that matches them. Only these two bench volumes are read or replaced; the dev stack is never addressed.

`seed.sh --restore-seed` is the way to get back to a seeded state. With a `seeded` snapshot made from the same sizes it restores that snapshot in about a minute instead of loading the events again; without one it seeds from scratch (`--reset` is implied) and saves the result as `seeded`. Pass different sizes and it reseeds and replaces the snapshot.

Scratch files live in `/mnt/data/liam/claude/temp/bench/` (override with `BENCH_DIR`): `backend.log`, `gc.log`, `backend.pid`, the copied `prism.jar` and `seed.json`.

`seed.json` is written mode 0600 and holds the admin login, the org and project ids and a SECRET and a PUBLIC (origin `http://localhost:3000`) API key per project. Read it with `jq`; never print the keys.

## Backend JVM

Started as `java -jar prism.jar --spring.profiles.active=bench` with these flags (override with `BENCH_JVM_OPTS`):

- `-XX:+UseZGC`: generational ZGC (the only mode on JDK 25), low pause like a production setup
- `-Xms4g -Xmx4g -XX:+AlwaysPreTouch`: fixed pre-touched heap, no resize or page-fault noise
- `-XX:+ExitOnOutOfMemoryError`
- `-Xlog:gc*` to `gc.log`

Virtual threads are on through `spring.threads.virtual.enabled` in `application.yml`. Everything else is the production configuration; `application-bench.yml` only supplies the connection values and non-secret bench keys.

## Synthetic data

The seeder is typed Bun/TypeScript in `seed/` (`bun install` once in `benchmarks/`): `config.ts` (ports, sizes, value sets), `sql.ts` (the named, parameterised statements), `clickhouse.ts` (official `@clickhouse/client`), `provisioner.ts` (setup, org, projects and keys through the public API), `event-loader.ts`, `registry.ts`, `arguments.ts` and the entry point `seed.ts`. The generator runs inside ClickHouse (`numbers()` plus hash functions, 5M-row insert chunks), so `events_hourly` is filled by the real materialized view and the seed checks that its `sum(event_count)` equals the raw row count per project.

- 30 event names with a power-law frequency, every third name has no value
- timestamps uniform over the last 30 days, `received_at` is the load time
- `actor_id` power-law over `rows/10` actors, 3% empty
- JSON properties: `env`(3), `region`(8), `platform`(5), `version`(20), `country`(30), `node_id`(500), `account_name`(`rows/5`, high), `request_id`(unique), plus numbers `level`, `duration_ms`, boolean `success` and a sparse `coupon`

The event and property registry is filled by the backend's scheduled refresh (every 5 minutes); `seed.sh` waits until both lists are non-empty for every project.

## Sessions and presence (`actors/`)

Measures the actor engine and the pages that read what it keeps, on its own compose project (`prism-actors`, ports 4xxxx, backend on 48080). The fixture is a Minecraft network: a proxy and three servers, about 18,000 players and 28 million events over 90 days, with about 50 players online.

```sh
benchmarks/actors/stack.sh up
benchmarks/actors/stack.sh start backend/build/libs/prism-backend-0.0.1-SNAPSHOT.jar
cd benchmarks
bun actors/bench.ts setup
bun actors/bench.ts history                         # about 28M events
bun actors/bench.ts build --label before            # time to the first complete build
bun actors/bench.ts live --seconds 600 &            # real-time traffic through the ingest API
bun actors/bench.ts cpu --seconds 50 --label before
bun actors/bench.ts queries --label before
bun actors/bench.ts ingest --label before
bun actors/bench.ts disk --label before
actors/stack.sh stop
```

To compare two builds, `stack.sh save <name>` after `history` and `stack.sh restore <name>` before the second one, so both start from the same data. An older jar does not start on a database a newer one has migrated. Results and snapshots live in `$TMPDIR/actorbench/` (override with `ACTORS_WORK_DIR`); `state.json` there holds an API key, never print it.

## Load tests

Tool: [k6](https://k6.io) for traffic generation, a Bun/TypeScript runner for orchestration, server-side sampling and reporting. Needs the bench stack up and seeded (`scripts/up.sh`, `scripts/seed.sh`).

### Install k6

`bin/k6` is git-ignored. Download the linux-amd64 release tarball and its `checksums.txt` from <https://github.com/grafana/k6/releases> into a new empty directory, check it with `sha256sum -c`, and copy only the `k6` binary out of the extract to `benchmarks/bin/k6`. (v2.4.0 was used for the first runs.) Nothing is ever executed from the download directory.

### Running

```sh
cd benchmarks && bun install
bun run bench -- ingest-batch --runs 3            # one scenario
bun run bench -- query --size all --runs 3        # a suite across small, medium and large
bun run bench -- all --smoke                      # every scenario, a few seconds each
bun run bench -- query-table --profile --runs 1   # attach a JFR recording to the backend
bun run baseline -- results results/<dir>...      # merge result directories into results/baseline.json
bun test runner                                   # aggregation and merge tests
```

Scenarios: `ingest-batch`, `ingest-public`, `ingest-mixed-invalid`, `query-timeseries`, `query-group-by`, `query-aggregations`, `query-table`, `query-filters`, `metadata`, `dashboards-crud`, `orgs-crud`, `auth`, `mixed`. Suites: `ingest`, `query`, `crud`, `others` (metadata, CRUD, auth, mixed), `quick` and `all`.

#### Quick check

`benchmarks/scripts/check.sh --label <build>` is the standard check for one build. It starts the stack, restores the `seeded` snapshot (see above), then runs `query --quick` (the five query scenarios, large project only) and `ingest --quick` (ingest-batch, ingest-public, ingest-mixed-invalid). Queries run first so they measure the seeded data; the ingest run adds rows afterwards and the next check restores again. `--all-groups` also runs `others --quick` (metadata, dashboards-crud, orgs-crud, auth, mixed). Wrap it in `flock "$TMPDIR/bench.lock"` when other agents may use the bench stack. Its wall time is the restore plus the runs; the first check also pays for the seed.

`--quick` on its own (`bun run bench -- quick --quick --label <build>`) runs the whole quick suite, including the other groups. It sets one run per scenario, a 5 s cooldown, the large project only (`--size` is ignored), 10 s windows and steps with a 2 s ramp, `mixed` for 60 s, an ingest ladder of 10k/20k/40k/80k events/s at batch sizes 10 (the failure case), 100 and 500, and query concurrency 8 and 32 over all shapes and ranges. `--label` is stored in every run manifest. Compare two runs with `bun run compare -- results/<baseline directory> results/<after directory>`: each argument is a directory holding the timestamped result directories of one build; it writes `after.md`, `after.json`, `compare.md` and `compare.json` into `results/`.

Only the `query-*` scenarios iterate `--size`. Every other scenario runs once on a fixed project: the ingest ladders on `large`, `metadata`, the CRUD scenarios, `auth` and `mixed` on `medium`. Ingest adds millions of rows to its project, so restore the seeded snapshot (`seed.sh --restore-seed`) before measuring queries again.

The full profile's ingest-batch sweep is batch sizes 1, 10, 100 and 500. The 1000 batch (over the 500-event limit, so it measures the refusal path) is not in the default sweep; run it with `bun run bench -- ingest-batch --set BENCH_BATCH_SIZES=1000`.

### Scenarios

| Scenario | What it does |
| --- | --- |
| `ingest-batch` | SECRET key. For each batch size (1, 10, 100, 500; see above for 1000) a `ramping-arrival-rate` scenario climbs a ladder of target events/s (2k to 160k, 30 s per step). Every step is tagged, so each has its own p50/p95/p99, error rate and throughput. The report's saturation table lists the highest step with p99 < 500 ms, errors < 0.1% and at least 95% of the target reached. |
| `ingest-public` | The same ladder with a PUBLIC key and its allowed `Origin` header, batch size 10 (`BENCH_BATCH_SIZE`). |
| `ingest-mixed-invalid` | The ladder with 5% invalid events (`BENCH_INVALID_RATIO`), batch size 100. Rejected events come back inside a 200 and show as `rejected/s`; only the generator's intended invalid mutations may be rejected. |
| `query-*` | Each query shape crossed with 1h/24h/7d/30d ranges, at fixed concurrency 1, 8 and 32 run one after the other (`constant-vus`, `--duration` per level). Session cookie from a `setup()` login. Shapes are in `k6/lib/queries.js`. |
| `metadata` | Properties, property values, event names, overview dashboard and admin metrics. |
| `dashboards-crud` | Create, list, get, update twice, revisions list, restore, delete. The definition is taken from the overview endpoint, so it matches the current schema version. |
| `orgs-crud` | Org, project, API key and invite create/read/update/delete cycles. Adding project members needs a second user, so members are exercised as list calls and the invite create/delete pair. |
| `auth` | Three phases: logins (Argon2-bound; 503 `server_busy` answers are counted in `auth_server_busy` and not as errors), `/auth/me` at a fixed rate, login+logout cycles. |
| `mixed` | Fixed total request rate (`--rate`, default 200/s) for `--duration` (default 600 s, 60 s in quick): 80% ingest batches, 15% queries, 5% light reads (me, orgs, dashboards, event names). |

### k6 variables

The runner sets these from its flags; use `--set` for the rest. `BENCH_SEED_FILE`, `BENCH_SUMMARY_FILE` and `BENCH_API_URL` are set by the runner. `BENCH_SIZE`, `BENCH_SMOKE`, `BENCH_DURATION` (seconds), `BENCH_STEP_SECONDS`, `BENCH_RAMP_SECONDS`, `BENCH_VUS`, `BENCH_RATE`, plus: `BENCH_LADDER` (events/s steps, comma separated), `BENCH_BATCH_SIZES`, `BENCH_BATCH_SIZE`, `BENCH_INVALID_RATIO`, `BENCH_CONCURRENCY` (default `1,8,32`), `BENCH_RANGES` (default `1h,24h,7d,30d`), `BENCH_PRE_VUS`, `BENCH_MAX_VUS`, `BENCH_GAP_SECONDS`.

A script can be run directly: `BENCH_SEED_FILE=... BENCH_SUMMARY_FILE=out.json bin/k6 run k6/scenarios/metadata.js`.

### Layout

- `k6/lib/`: `config.js` (seed file, parameters), `http.js`, `auth.js` (login, session headers), `data.js` (event and batch generators), `vocabulary.js` (the seeder's value sets), `queries.js` (query shapes), `ladder.js` (stepped arrival rate), `ingest.js`, `query-scenario.js`, `thresholds.js` (declares the tagged sub-metrics so the summary includes them), `summary.js`.
- `k6/scenarios/`: one entry script per scenario.
- `runner/`: `bench.ts` (entry), `arguments.ts`, `compare.ts` (+ test), `scenarios.ts`, `k6.ts`, `server-stats.ts`, `manifest.ts`, `jfr.ts`, `aggregate.ts` (+ test), `report.ts`, `config.ts`.

### Results

`results/<UTC timestamp>/` holds `report.json` and `report.md` and, per scenario, size and run, `<scenario>/<size>/run-<n>/`:

- `summary.json`: the full k6 end-of-test data, including every tagged sub-metric
- `manifest.json`: git sha (and whether `backend/` has uncommitted changes), scenario, parameters, JVM flags read from the running process, event count of the project, CPU/memory/kernel/k6/bun versions, k6 exit code, plus for ingest runs the accepted, rejected, `invalid_actor_context`, unexpected and failed event counts and any failure reason
- `server-stats.json`: 1 s samples of the backend process (CPU %, RSS, threads from `/proc`), ClickHouse (`system.metrics`, `system.processes`) and Postgres (`pg_stat_activity` connection counts), the GC cycle count from the GC log, and any sampling errors
- `k6.log`: k6 console output
- `clickhouse-stats.json`: what ClickHouse did inside the run's window (see below)
- `profile.jfr` with `--profile`: dumped through `jcmd JFR.start/dump/stop` (settings `profile`); open it with JDK Mission Control or `jfr print --events jdk.ExecutionSample`

`clickhouse-stats.json` is read after the run, once `SYSTEM FLUSH ASYNC INSERT QUEUE` and `SYSTEM FLUSH LOGS` have run, from the bench database's logs and parts, all filtered to the run's window:

- `queries.<kind>` (Select, Insert, ...) from `system.query_log`: query count, failed count, p50/p95 and sum of `query_duration_ms`, `read_rows`, `read_bytes`, `result_rows`, peak `memory_usage`, CPU seconds (`UserTimeMicroseconds` + `SystemTimeMicroseconds`) and `OSReadBytes`. Only the backend's statements are counted: the runner's `SYSTEM` commands and any statement on `system.*` are left out. ClickHouse does not tag queries per scenario here, so the figures are per run and per scenario, not per query shape.
- `asyncInserts` from `system.asynchronous_insert_log`: flush count, inserted rows, and the mean lag from acknowledgement to flush, in ms. Rows are selected by acknowledgement time.
- `parts` from `system.part_log`: parts created, merges, merged rows and merged bytes (bytes the merges read).
- `tables`: parts, rows and bytes on disk per table of the bench database after the run (`system.parts`).

`report.md` lists the median and min-max range of each figure across the runs of a scenario, under "ClickHouse figure"; `report.json` holds the same names under `clickhouse`. Runs whose collection failed are noted under sampling errors and left out of the medians. `compare` does not diff these figures yet.

The report aggregates each row (scenario and tags) across runs as median with min-max, for req/s, accepted/s, rejected/s, failed/s, p50/p95/p99 and error rate, plus the peak CPU, RSS, ClickHouse and Postgres figures per run. Ingest throughput counts accepted (stored) events, and a per-run table lists accepted, rejected, `invalid_actor_context` and failed event counts. A run whose k6 process exits non-zero, or an ingest run with any unexpected rejected event (any rejection at all in the scenarios whose generator only sends valid events), is excluded from the aggregate and counted as failed.

`results/baseline.md` and `baseline.json` hold the committed baseline of a full pass, built with `bun run baseline`; it also writes `baseline-tables.md`, the generic per-scenario report.

Notes: the load generator shares the machine with the backend and the databases, so absolute numbers include that contention; compare runs on the same machine. The query tests run against whatever the seed holds (`seed.sh --medium/--large` change the sizes); the manifest records the event count.
