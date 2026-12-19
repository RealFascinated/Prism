---
name: run-benchmarks
description: Use when benchmarking Prism, measuring or comparing performance, or hunting a performance root cause (ingest throughput, query latency, load tests, JFR profiling). Covers the isolated prism-bench stack, quick vs full runs, baselines, background runs, findings and the before/after chart.
---

# Benchmarking Prism

Details live in `benchmarks/README.md`; read it for flags, scenarios and result layout. This skill is the workflow and the rules.

## Stack

- Only the isolated `prism-bench` compose project (`docker/compose.bench.yml`, own volumes and ports, backend on 18080, profile `application-bench.yml`). Never the dev stack, never `down -v` on dev volumes.
- `benchmarks/scripts/up.sh` starts it and the jar, `seed.sh` seeds it, `down.sh` stops it (`down.sh --wipe` deletes only the bench volumes). `cd benchmarks && bun install` once; k6 goes in `benchmarks/bin/k6` (see README).
- Snapshots: `snapshot.sh save|restore <name>` archives and restores only the bench Postgres and ClickHouse volumes. `seed.sh --restore-seed` restores the `seeded` snapshot (seeds and saves it when none matches the sizes). Use it instead of reseeding.
- Ingest adds millions of rows, so restore the seeded snapshot before measuring queries again.
- Every bench command runs under `flock "$TMPDIR/bench.lock"` when another agent may touch the stack.

## Quick vs full

- The standard check is `flock "$TMPDIR/bench.lock" benchmarks/scripts/check.sh --label <build>`: restores the seeded snapshot, then `query --quick` (large project) and `ingest --quick`. Add `--all-groups` only when metadata, CRUD, auth or mixed matter. Aim for under 10 minutes including the restore; report its wall time.
- Full runs (`bun run bench -- all --runs 3`, `--huge` seed) only when the user asks. The full ingest sweep is batch sizes 1/10/100/500; the 1000 refusal path is `--set BENCH_BATCH_SIZES=1000`.
- Run check and the suites with `run_in_background`; wait once for the completion notice. The background cap is 2 hours. Never poll or sleep-loop.
- Check the gradle lock (`$TMPDIR/gradle.lock`, see the run-gradle skill) and running builds first: concurrent builds make the numbers noisy. Wait for them, or say the numbers are noisy.

## Workflow

1. Before changing anything, record a multi-run baseline on the current code (several `--label baseline` runs, or `--runs 3`). Note the git sha; the manifest records it.
2. Make the change, rebuild with `up.sh`, restore the seeded snapshot, rerun the same suites on the same data.
3. Compare: `bun run compare -- results/<baseline dir> results/<after dir>` (writes `compare.md`). Full passes merge with `bun run baseline -- results results/<dir>...`.
4. Each run writes `clickhouse-stats.json` (query_log work per kind, async insert flushes and lag, part creation and merges, on-disk size per table) and `report.md` shows it under "ClickHouse figure". Read it for insert-side and merge-side causes before reaching for JFR.
5. For root causes, add `--profile` (JFR, `profile.jfr` per run) and read it with `jfr print --events jdk.ExecutionSample` or JDK Mission Control.
6. Write findings (numbers, hot frames, root cause, fix) to `$TMPDIR/bench-<topic>.md`.
7. Finish with a before/after chart using the chart-style skill.

## Results

`benchmarks/results/<UTC timestamp>/` is large and git-ignored. Commit only `results/baseline.md` and `results/baseline.json`, and only when a full baseline is refreshed.

## Rules

- No caching to win numbers (no application-level caching for now); fix root causes at the lowest layer.
- No manual-SQL jank or one-off table tweaks to speed a run; schema changes are new migrations.
- Ingest acknowledges after ClickHouse has stored the rows: concurrent requests are grouped (`prism.ingest.commit`, default 50 ms linger, 10 000 rows or 10 MiB per insert) into one synchronous insert per table, and a batch ledger (`ingest_batches`) makes a retried batch a replay. Metric points are the exception: they are acknowledged once ClickHouse has buffered them (async insert, `prism.clickhouse.buffered-insert-busy-timeout`) and are visible after that timeout. Request latency therefore includes up to the linger plus the group's insert, and ClickHouse CPU per 1k events falls as groups grow. Judge ingest by CPU per 1k events at several load levels, not by one latency figure.
- Compare only runs on the same machine, data and load; one run is not a baseline.
- Every ingest run accounts events as accepted (stored), rejected (inside HTTP 200, including `invalid_actor_context`) and failed (no valid 200). The manifest and `report.md` show these per run, and report rows use accepted/s, rejected/s and failed/s; ingest throughput and saturation use accepted events/s. The runner fails a run loudly (non-zero exit, run counted failed and excluded from aggregates) when any event is rejected unexpectedly: any rejection in `ingest-batch`, `ingest-public` or `mixed`, and any code other than the intended invalid mutations in `ingest-mixed-invalid` (so `invalid_actor_context` always fails). The generator omits Prism-enriched keys such as `country`; never add a key a pack sets itself.
- Never print the keys in `seed.json`.
