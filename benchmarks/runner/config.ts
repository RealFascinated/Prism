import { createClient } from "@clickhouse/client";
import { resolve } from "node:path";
import { API_URL, BENCH_DIRECTORY, CLICKHOUSE, SEED_FILE, type ProjectSize } from "../seed/config.ts";

export { API_URL, CLICKHOUSE, SEED_FILE };

/** A new ClickHouse client for the bench's own reads; the caller closes it when done. */
export function createBenchClient() {
	return createClient({ url: CLICKHOUSE.url, username: CLICKHOUSE.username, password: CLICKHOUSE.password, database: CLICKHOUSE.database });
}

const BENCH_ROOT = resolve(import.meta.dir, "..");
export const REPOSITORY_ROOT = resolve(BENCH_ROOT, "..");
export const K6_BINARY = resolve(BENCH_ROOT, "bin/k6");
export const K6_SCRIPTS = resolve(BENCH_ROOT, "k6/scenarios");
export const RESULTS_DIRECTORY = resolve(BENCH_ROOT, "results");

export const BACKEND_PID_FILE = `${BENCH_DIRECTORY}/backend.pid`;
export const GC_LOG_FILE = `${BENCH_DIRECTORY}/gc.log`;
export const POSTGRES_URL = process.env.BENCH_POSTGRES_URL ?? "postgres://prism:prism@127.0.0.1:25432/prism";
/** The database {@link POSTGRES_URL} selects, matched against `pg_stat_activity.datname` when connection counts are sampled. */
export const POSTGRES_DATABASE = new URL(POSTGRES_URL).pathname.slice(1);

/** A ladder step passes when p99 stays under this many milliseconds. */
export const SATURATION_P99_MS = 500;
/** ... and fewer than this share of requests fail. */
export const SATURATION_MAX_ERROR_RATE = 0.001;
/** ... and the load generator reached at least this share of the step's target rate. */
export const SATURATION_MIN_ACHIEVED = 0.95;

export const SAMPLE_INTERVAL_MS = 1000;

/** Everything one scenario execution is parameterised by; mirrors the `BENCH_*` variables the k6 scripts read. */
export interface RunParameters {
	size: ProjectSize;
	smoke: boolean;
	/** Seconds per measured window: a query concurrency level, a CRUD cycle or the mixed run. */
	durationSeconds: number;
	/** Seconds each ladder step is held. */
	stepSeconds: number;
	/** Seconds each ladder step spends ramping to its rate before it is held. */
	rampSeconds: number;
	vus?: number;
	rate?: number;
	/** Extra `BENCH_*` variables passed through untouched. */
	extra: Record<string, string>;
}
