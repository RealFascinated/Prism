---
name: run-benchmarks
description: Use when benchmarking Prism, measuring or comparing performance, or hunting a performance root cause (ingest throughput, query latency, load tests, JFR profiling). Covers the isolated prism-bench stack, quick vs full runs, baselines, background runs, findings and the before/after chart.
---

# Benchmarking Prism

Details live in `benchmarks/README.md`; read it for flags, scenarios and result layout. This skill is the workflow and the rules.

## Stack

- Only the isolated `prism-bench` compose project (`docker/compose.bench.yml`, own volumes and ports, backend on 18080, profile `application-bench.yml`). Never the dev stack, never `down -v` on dev volumes.
- `benchmarks/scripts/up.sh` starts it and the jar, `seed.sh` seeds it, `down.sh` stops it (`down.sh --wipe` deletes only the bench volumes). `cd benchmarks && bun install` once; k6 goes in `benchmarks/bin/k6` (see README).
- Ingest adds millions of rows, so `seed.sh --reset` before measuring queries.

## Quick vs full

- A normal check is the quick profile: `cd benchmarks && bun run bench -- quick --quick --label <build>` (about 9 minutes per build, large project only). Aim for ~20 minutes total for a check.
- Full runs (`bun run bench -- all --runs 3`, `--huge` seed) only when the user asks.
- Split suites (`ingest`, `query`, `crud`, or single scenarios) and run each with `run_in_background`; wait once for the completion notice. The background cap is 2 hours. Never poll or sleep-loop.
- Check the gradle lock (`$TMPDIR/gradle.lock`, see the run-gradle skill) and running builds first: concurrent builds make the numbers noisy. Wait for them, or say the numbers are noisy.

## Workflow

1. Before changing anything, record a multi-run baseline on the current code (several `--label baseline` runs, or `--runs 3`). Note the git sha; the manifest records it.
2. Make the change, rebuild with `up.sh`, rerun the same suites on the same data.
3. Compare: `bun run compare -- results/<baseline dir> results/<after dir>` (writes `compare.md`). Full passes merge with `bun run baseline -- results results/<dir>...`.
4. For root causes, add `--profile` (JFR, `profile.jfr` per run) and read it with `jfr print --events jdk.ExecutionSample` or JDK Mission Control.
5. Write findings (numbers, hot frames, root cause, fix) to `$TMPDIR/bench-<topic>.md`.
6. Finish with a before/after chart using the chart-style skill.

## Results

`benchmarks/results/<UTC timestamp>/` is large and git-ignored. Commit only `results/baseline.md` and `results/baseline.json`, and only when a full baseline is refreshed.

## Rules

- No caching to win numbers (no application-level caching for now); fix root causes at the lowest layer.
- No manual-SQL jank or one-off table tweaks to speed a run; schema changes are new migrations.
- Ingest acknowledges before ClickHouse flushes (async insert, `wait_for_async_insert=0`, 60 s busy timeout) and inserts the metric series through the async buffer waiting for the flush (`wait_for_async_insert=1`, 25 ms busy timeout); both are by design. Flushed-part counts and merge load show up in ClickHouse, not in request latency.
- Compare only runs on the same machine, data and load; one run is not a baseline.
- Never print the keys in `seed.json`.
