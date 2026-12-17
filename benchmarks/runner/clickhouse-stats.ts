import { createClient } from "@clickhouse/client";
import { CLICKHOUSE } from "./config.ts";
import { spread, type Spread } from "./aggregate.ts";

/** Start and end of one scenario run; every log figure is taken from the rows inside this window. */
export interface RunWindow {
	start: Date;
	end: Date;
}

export interface QueryKindStats {
	queries: number;
	failed: number;
	durationP50Ms: number;
	durationP95Ms: number;
	durationSumMs: number;
	readRows: number;
	readBytes: number;
	resultRows: number;
	memoryPeakBytes: number;
	cpuSeconds: number;
	osReadBytes: number;
}

export interface AsyncInsertStats {
	flushes: number;
	insertedRows: number;
	/** Mean time from an insert being acknowledged to its buffer being flushed. */
	averageLagMs: number;
}

export interface PartStats {
	created: number;
	merges: number;
	mergedRows: number;
	/** Bytes the merges read, i.e. the input volume of the merges. */
	mergedBytes: number;
}

export interface TableStats {
	parts: number;
	rows: number;
	bytesOnDisk: number;
}

export interface ClickhouseStats {
	/** Finished and failed queries of the window, keyed by `query_kind` (Select, Insert, ...). */
	queries: Record<string, QueryKindStats>;
	asyncInserts: AsyncInsertStats;
	parts: PartStats;
	/** On-disk state of every table of the bench database after the run. */
	tables: Record<string, TableStats>;
	/** Why the figures are missing; a run with errors is left out of the cross-run aggregate. */
	errors: string[];
}

/**
 * Leaves out the runner's own statements (`SYSTEM FLUSH`, the sampler's and the log reads on `system.*`), which share
 * the backend's user; everything else the backend sends is counted.
 */
const EXCLUDE_RUNNER_QUERIES = "query_kind != 'System' AND query NOT ILIKE '%system.%'";

const QUERY_STATS = `
SELECT
	query_kind,
	countIf(type = 'QueryFinish') AS queries,
	countIf(type = 'ExceptionWhileProcessing') AS failed,
	quantileIf(0.5)(query_duration_ms, type = 'QueryFinish') AS duration_p50_ms,
	quantileIf(0.95)(query_duration_ms, type = 'QueryFinish') AS duration_p95_ms,
	sumIf(query_duration_ms, type = 'QueryFinish') AS duration_sum_ms,
	sumIf(read_rows, type = 'QueryFinish') AS read_rows,
	sumIf(read_bytes, type = 'QueryFinish') AS read_bytes,
	sumIf(result_rows, type = 'QueryFinish') AS result_rows,
	maxIf(memory_usage, type = 'QueryFinish') AS memory_peak_bytes,
	sumIf(ProfileEvents['UserTimeMicroseconds'] + ProfileEvents['SystemTimeMicroseconds'], type = 'QueryFinish') AS cpu_microseconds,
	sumIf(ProfileEvents['OSReadBytes'], type = 'QueryFinish') AS os_read_bytes
FROM system.query_log
WHERE ${windowFilter("event_date", "event_time_microseconds")}
	AND user = {user:String}
	AND ${EXCLUDE_RUNNER_QUERIES}
	AND type IN ('QueryFinish', 'ExceptionWhileProcessing')
GROUP BY query_kind`;

/** Rows are selected by the time they were acknowledged, so the flushes that follow the run still count towards it. */
const ASYNC_INSERT_STATS = `
SELECT
	uniqExact(flush_query_id) AS flushes,
	sum(rows) AS inserted_rows,
	avgOrNull(dateDiff('millisecond', event_time_microseconds, flush_time_microseconds)) AS average_lag_ms
FROM system.asynchronous_insert_log
WHERE ${windowFilter("event_date", "event_time_microseconds")}
	AND database = {database:String}
	AND status = 'Ok'`;

const PART_STATS = `
SELECT
	countIf(event_type = 'NewPart') AS parts_created,
	countIf(event_type = 'MergeParts') AS merges,
	sumIf(rows, event_type = 'MergeParts') AS merged_rows,
	sumIf(read_bytes, event_type = 'MergeParts') AS merged_bytes
FROM system.part_log
WHERE ${windowFilter("event_date", "event_time_microseconds")}
	AND database = {database:String}
	AND exception = ''`;

const TABLE_STATS = `
SELECT table, count() AS parts, sum(rows) AS table_rows, sum(bytes_on_disk) AS bytes_on_disk
FROM system.parts
WHERE database = {database:String} AND active
GROUP BY table`;

/** Filters a log table to the window: the partition date first so ClickHouse prunes parts, then the exact time. */
function windowFilter(dateColumn: string, timeColumn: string): string {
	return `${dateColumn} BETWEEN toDate(toDateTime64({windowStart:String}, 6, 'UTC')) AND toDate(toDateTime64({windowEnd:String}, 6, 'UTC'))
	AND ${timeColumn} BETWEEN toDateTime64({windowStart:String}, 6, 'UTC') AND toDateTime64({windowEnd:String}, 6, 'UTC')`;
}

/** ClickHouse reads `YYYY-MM-DD hh:mm:ss.sss` as UTC when the parameter is parsed with toDateTime64 and a UTC zone. */
function timestampParameter(date: Date): string {
	return date.toISOString().replace("T", " ").replace("Z", "");
}

function numberOf(value: unknown): number {
	return Number(value ?? 0);
}

interface QueryRow {
	query_kind: string;
	queries: string;
	failed: string;
	duration_p50_ms: number;
	duration_p95_ms: number;
	duration_sum_ms: string;
	read_rows: string;
	read_bytes: string;
	result_rows: string;
	memory_peak_bytes: string;
	cpu_microseconds: string;
	os_read_bytes: string;
}

interface AsyncInsertRow {
	flushes: string;
	inserted_rows: string;
	average_lag_ms: number | null;
}

interface PartRow {
	parts_created: string;
	merges: string;
	merged_rows: string;
	merged_bytes: string;
}

interface TableRow {
	table: string;
	parts: string;
	table_rows: string;
	bytes_on_disk: string;
}

/**
 * Flushes ClickHouse's asynchronous buffer and system logs, then reads what the window did: query and insert work,
 * async insert flushes, part creation and merges, and the on-disk size of every table. Failures are recorded in
 * `errors` rather than thrown, so a missing log never aborts a benchmark run.
 */
export async function collectClickhouseStats(window: RunWindow): Promise<ClickhouseStats> {
	const client = createClient({
		url: CLICKHOUSE.url,
		username: CLICKHOUSE.username,
		password: CLICKHOUSE.password,
		database: CLICKHOUSE.database,
	});
	const parameters = {
		windowStart: timestampParameter(window.start),
		windowEnd: timestampParameter(window.end),
		user: CLICKHOUSE.username,
		database: CLICKHOUSE.database,
	};
	try {
		await client.command({ query: "SYSTEM FLUSH ASYNC INSERT QUEUE" });
		await client.command({ query: "SYSTEM FLUSH LOGS" });
		const queryRows = await (await client.query({ query: QUERY_STATS, query_params: parameters, format: "JSONEachRow" })).json<QueryRow>();
		const [insertRow] = await (await client.query({ query: ASYNC_INSERT_STATS, query_params: parameters, format: "JSONEachRow" })).json<AsyncInsertRow>();
		const [partRow] = await (await client.query({ query: PART_STATS, query_params: parameters, format: "JSONEachRow" })).json<PartRow>();
		const tableRows = await (await client.query({ query: TABLE_STATS, query_params: parameters, format: "JSONEachRow" })).json<TableRow>();
		return {
			queries: Object.fromEntries(queryRows.map((row) => [row.query_kind, toQueryStats(row)])),
			asyncInserts: {
				flushes: numberOf(insertRow.flushes),
				insertedRows: numberOf(insertRow.inserted_rows),
				averageLagMs: numberOf(insertRow.average_lag_ms),
			},
			parts: {
				created: numberOf(partRow.parts_created),
				merges: numberOf(partRow.merges),
				mergedRows: numberOf(partRow.merged_rows),
				mergedBytes: numberOf(partRow.merged_bytes),
			},
			tables: Object.fromEntries(
				tableRows.map((row) => [row.table, { parts: numberOf(row.parts), rows: numberOf(row.table_rows), bytesOnDisk: numberOf(row.bytes_on_disk) }]),
			),
			errors: [],
		};
	} catch (failure) {
		return {
			queries: {},
			asyncInserts: { flushes: 0, insertedRows: 0, averageLagMs: 0 },
			parts: { created: 0, merges: 0, mergedRows: 0, mergedBytes: 0 },
			tables: {},
			errors: [`clickhouse stats: ${failure instanceof Error ? failure.message : String(failure)}`],
		};
	} finally {
		await client.close();
	}
}

function toQueryStats(row: QueryRow): QueryKindStats {
	return {
		queries: numberOf(row.queries),
		failed: numberOf(row.failed),
		durationP50Ms: numberOf(row.duration_p50_ms),
		durationP95Ms: numberOf(row.duration_p95_ms),
		durationSumMs: numberOf(row.duration_sum_ms),
		readRows: numberOf(row.read_rows),
		readBytes: numberOf(row.read_bytes),
		resultRows: numberOf(row.result_rows),
		memoryPeakBytes: numberOf(row.memory_peak_bytes),
		cpuSeconds: numberOf(row.cpu_microseconds) / 1_000_000,
		osReadBytes: numberOf(row.os_read_bytes),
	};
}

/** One flat figure per name, e.g. `queries.Select.durationP95Ms` or `tables.events.bytesOnDisk`, so runs compare key by key. */
export function flattenClickhouseStats(stats: ClickhouseStats): Record<string, number> {
	const figures: Record<string, number> = {};
	for (const [kind, kindStats] of Object.entries(stats.queries)) {
		for (const [figure, value] of Object.entries(kindStats)) {
			figures[`queries.${kind}.${figure}`] = value;
		}
	}
	for (const [figure, value] of Object.entries(stats.asyncInserts)) {
		figures[`asyncInserts.${figure}`] = value;
	}
	for (const [figure, value] of Object.entries(stats.parts)) {
		figures[`parts.${figure}`] = value;
	}
	for (const [table, tableStats] of Object.entries(stats.tables)) {
		for (const [figure, value] of Object.entries(tableStats)) {
			figures[`tables.${table}.${figure}`] = value;
		}
	}
	return figures;
}

/**
 * The median and range of every figure across runs. Runs with errors are left out, since their missing sections
 * would read as zero; a figure a run did not produce (a query kind that never ran) is taken from the runs that did.
 */
export function aggregateClickhouse(runs: ClickhouseStats[]): Record<string, Spread> {
	const flattened = runs.filter((run) => run.errors.length === 0).map(flattenClickhouseStats);
	const names = new Set(flattened.flatMap((figures) => Object.keys(figures)));
	const aggregated: Record<string, Spread> = {};
	for (const name of names) {
		aggregated[name] = spread(flattened.flatMap((figures) => (name in figures ? [figures[name]] : [])));
	}
	return aggregated;
}
