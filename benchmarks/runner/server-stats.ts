import { createClient } from "@clickhouse/client";
import { SQL } from "bun";
import { readFileSync, statSync, openSync, readSync, closeSync, existsSync } from "node:fs";
import { BACKEND_PID_FILE, CLICKHOUSE, GC_LOG_FILE, POSTGRES_DATABASE, POSTGRES_URL, SAMPLE_INTERVAL_MS } from "./config.ts";
import { spread, type Spread } from "./aggregate.ts";

/** Linux reports process CPU time in clock ticks; USER_HZ is 100 on every mainstream kernel build. */
const CLOCK_TICKS_PER_SECOND = 100;
const GC_LOG_TAIL_BYTES = 512 * 1024;
const CLICKHOUSE_METRICS = ["Query", "HTTPConnection", "MemoryTracking", "BackgroundMergesAndMutationsPoolTask", "PartMutation"];

const SELECT_CLICKHOUSE_METRICS = "SELECT metric, value FROM system.metrics WHERE metric IN {names:Array(String)}";
const SELECT_CLICKHOUSE_PROCESSES =
	"SELECT count() AS queries, sum(memory_usage) AS memory_bytes FROM system.processes WHERE query_id != {ownQueryId:String}";

export interface Sample {
	elapsedSeconds: number;
	cpuPercent?: number;
	rssMegabytes?: number;
	threads?: number;
	clickhouseQueries?: number;
	clickhouseMemoryBytes?: number;
	clickhouseMetrics?: Record<string, number>;
	postgresConnections?: number;
	postgresActive?: number;
}

export interface ServerStats {
	samples: Sample[];
	gcCycles?: number;
	/** Messages of sampling failures, one per distinct message, so a missing series is explained. */
	errors: string[];
	summary: Record<string, Spread>;
}

function backendPid(): number | undefined {
	return existsSync(BACKEND_PID_FILE) ? Number(readFileSync(BACKEND_PID_FILE, "utf8").trim()) : undefined;
}

/** Cumulative CPU seconds of a process; the command name in `stat` may contain spaces, so fields start after `)`. */
function cpuSeconds(pid: number): number {
	const stat = readFileSync(`/proc/${pid}/stat`, "utf8");
	const fields = stat.slice(stat.lastIndexOf(")") + 2).split(" ");
	return (Number(fields[11]) + Number(fields[12])) / CLOCK_TICKS_PER_SECOND;
}

function statusField(pid: number, field: string): number {
	const match = new RegExp(`^${field}:\\s+(\\d+)`, "m").exec(readFileSync(`/proc/${pid}/status`, "utf8"));
	return match ? Number(match[1]) : Number.NaN;
}

/** The highest `GC(n)` id in the tail of the GC log; ids count collection cycles since JVM start. */
export function lastGcId(logText: string): number | undefined {
	let highest: number | undefined;
	for (const match of logText.matchAll(/GC\((\d+)\)/g)) {
		highest = Math.max(highest ?? 0, Number(match[1]));
	}
	return highest;
}

function readGcId(): number | undefined {
	if (!existsSync(GC_LOG_FILE)) {
		return undefined;
	}
	const size = statSync(GC_LOG_FILE).size;
	const start = Math.max(0, size - GC_LOG_TAIL_BYTES);
	const buffer = Buffer.alloc(size - start);
	const descriptor = openSync(GC_LOG_FILE, "r");
	try {
		readSync(descriptor, buffer, 0, buffer.length, start);
	} finally {
		closeSync(descriptor);
	}
	return lastGcId(buffer.toString("utf8"));
}

/**
 * Samples the backend process (CPU, RSS, threads from /proc), ClickHouse (system.metrics and system.processes through
 * the official client) and Postgres (pg_stat_activity through Bun's built-in driver) once a second while a scenario
 * runs. Every query is parameterised.
 */
export class ServerSampler {
	private readonly samples: Sample[] = [];
	private readonly errors = new Set<string>();
	private readonly clickhouse = createClient({
		url: CLICKHOUSE.url,
		username: CLICKHOUSE.username,
		password: CLICKHOUSE.password,
		database: CLICKHOUSE.database,
	});
	private readonly postgres = new SQL({ url: POSTGRES_URL, max: 1 });
	private timer?: ReturnType<typeof setInterval>;
	private startedAt = 0;
	private startGcId?: number;
	private lastCpu?: { seconds: number; at: number };
	private inFlight?: Promise<void>;

	start(): void {
		this.startedAt = Date.now();
		this.startGcId = readGcId();
		this.timer = setInterval(() => {
			this.inFlight ??= this.sample().finally(() => {
				this.inFlight = undefined;
			});
		}, SAMPLE_INTERVAL_MS);
	}

	async stop(): Promise<ServerStats> {
		clearInterval(this.timer);
		await this.inFlight;
		const endGcId = readGcId();
		await Promise.allSettled([this.clickhouse.close(), this.postgres.close()]);
		const gcCycles = this.startGcId !== undefined && endGcId !== undefined ? endGcId - this.startGcId : undefined;
		return { samples: this.samples, gcCycles, errors: [...this.errors], summary: this.summarise() };
	}

	private async sample(): Promise<void> {
		const sample: Sample = { elapsedSeconds: (Date.now() - this.startedAt) / 1000 };
		await Promise.all([this.sampleProcess(sample), this.sampleClickhouse(sample), this.samplePostgres(sample)]);
		this.samples.push(sample);
	}

	private async sampleProcess(sample: Sample): Promise<void> {
		try {
			const pid = backendPid();
			if (pid === undefined) {
				throw new Error("no backend pid file");
			}
			const seconds = cpuSeconds(pid);
			const now = Date.now();
			if (this.lastCpu) {
				sample.cpuPercent = (100 * (seconds - this.lastCpu.seconds)) / ((now - this.lastCpu.at) / 1000);
			}
			this.lastCpu = { seconds, at: now };
			sample.rssMegabytes = statusField(pid, "VmRSS") / 1024;
			sample.threads = statusField(pid, "Threads");
		} catch (failure) {
			this.errors.add(`process: ${(failure as Error).message}`);
		}
	}

	private async sampleClickhouse(sample: Sample): Promise<void> {
		try {
			const metrics = await this.clickhouse.query({
				query: SELECT_CLICKHOUSE_METRICS,
				query_params: { names: CLICKHOUSE_METRICS },
				format: "JSONEachRow",
			});
			sample.clickhouseMetrics = Object.fromEntries(
				(await metrics.json<{ metric: string; value: string }>()).map((row) => [row.metric, Number(row.value)]),
			);
			const ownQueryId = `bench-sampler-${this.startedAt}-${this.samples.length}`;
			const processes = await this.clickhouse.query({
				query: SELECT_CLICKHOUSE_PROCESSES,
				query_params: { ownQueryId },
				query_id: ownQueryId,
				format: "JSONEachRow",
			});
			const [row] = await processes.json<{ queries: string; memory_bytes: string }>();
			sample.clickhouseQueries = Number(row.queries);
			sample.clickhouseMemoryBytes = Number(row.memory_bytes);
		} catch (failure) {
			this.errors.add(`clickhouse: ${(failure as Error).message}`);
		}
	}

	private async samplePostgres(sample: Sample): Promise<void> {
		try {
			const rows = await this.postgres`
				SELECT count(*)::int AS total, (count(*) FILTER (WHERE state = 'active'))::int AS active
				FROM pg_stat_activity
				WHERE datname = ${POSTGRES_DATABASE} AND backend_type = 'client backend'`;
			sample.postgresConnections = rows[0].total;
			sample.postgresActive = rows[0].active;
		} catch (failure) {
			this.errors.add(`postgres: ${(failure as Error).message}`);
		}
	}

	private summarise(): Record<string, Spread> {
		const series: Record<string, (keyof Sample)[]> = {
			cpuPercent: ["cpuPercent"],
			rssMegabytes: ["rssMegabytes"],
			threads: ["threads"],
			clickhouseQueries: ["clickhouseQueries"],
			clickhouseMemoryBytes: ["clickhouseMemoryBytes"],
			postgresConnections: ["postgresConnections"],
			postgresActive: ["postgresActive"],
		};
		const summary: Record<string, Spread> = {};
		for (const [name, [key]] of Object.entries(series)) {
			const values = this.samples.map((sample) => sample[key]).filter((value): value is number => typeof value === "number" && Number.isFinite(value));
			if (values.length > 0) {
				summary[name] = spread(values);
			}
		}
		return summary;
	}
}
