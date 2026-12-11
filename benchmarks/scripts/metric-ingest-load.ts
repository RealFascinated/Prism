/**
 * Sends a fixed number of metric ingest requests to the bench backend under a fresh project and prints the request
 * latency percentiles together with what ClickHouse recorded for the project's series queries and the series parts.
 * Usage: bun scripts/metric-ingest-load.ts <requests> <concurrency>
 */
import { createHash, randomUUID } from "node:crypto";
import { execFileSync } from "node:child_process";

const API_URL = "http://127.0.0.1:18080";
const CLICKHOUSE_URL = "http://127.0.0.1:28123";
const REQUESTS = Number(process.argv[2] ?? 2000);
const CONCURRENCY = Number(process.argv[3] ?? 16);
const POINTS_PER_REQUEST = 20;
const METRICS = 4;
const SERIES_PER_METRIC = 50;

function postgres(sql: string): void {
	execFileSync("docker", ["exec", "prism-bench-postgres-1", "psql", "-q", "-h", "127.0.0.1", "-p", "25432", "-U", "prism", "prism", "-c", sql]);
}

async function clickhouse(sql: string): Promise<string> {
	const response = await fetch(`${CLICKHOUSE_URL}/?user=prism&password=prism&database=${process.env.CLICKHOUSE_DATABASE ?? "prism"}`, { method: "POST", body: sql });
	if (!response.ok) {
		throw new Error(await response.text());
	}
	return (await response.text()).trim();
}

function createProject(): { projectId: string; key: string } {
	const orgId = randomUUID();
	const projectId = randomUUID();
	const key = `prism_${randomUUID()}`;
	const hash = createHash("sha256").update(key).digest("hex");
	postgres(`INSERT INTO orgs (id, slug, name) VALUES ('${orgId}', 'org-${orgId}', 'Org')`);
	postgres(`INSERT INTO projects (id, org_id, slug, name, retention_days) VALUES ('${projectId}', '${orgId}', 'p', 'P', 30)`);
	postgres(`INSERT INTO api_keys (project_id, name, kind, key_prefix, key_hash, allowed_origins) VALUES ('${projectId}', 'k', 'SECRET', 'prism_', decode('${hash}', 'hex'), '{}')`);
	return { projectId, key };
}

function body(requestIndex: number): string {
	const end = Date.now();
	const metrics = [];
	for (let pointIndex = 0; pointIndex < POINTS_PER_REQUEST; pointIndex++) {
		metrics.push({
			name: `bench_metric_${pointIndex % METRICS}`,
			kind: "counter",
			labels: { id: String((requestIndex * 7 + pointIndex * 13) % SERIES_PER_METRIC) },
			start: end - 10_000,
			end,
			value: 1,
		});
	}
	return JSON.stringify({ batch_id: randomUUID(), sent_at: new Date().toISOString(), metrics });
}

const { projectId, key } = createProject();
const latencies: number[] = [];
let failures = 0;
let next = 0;
const startedAt = (await clickhouse("SELECT now()")).trim();

async function worker(): Promise<void> {
	while (next < REQUESTS) {
		const requestIndex = next++;
		const requestBody = body(requestIndex);
		const begin = performance.now();
		const response = await fetch(`${API_URL}/api/v1/ingest`, {
			method: "POST",
			headers: { "Content-Type": "application/json", Authorization: `Bearer ${key}` },
			body: requestBody,
		});
		await response.arrayBuffer();
		latencies.push(performance.now() - begin);
		if (response.status !== 200) {
			failures++;
		}
	}
}

const wallStart = performance.now();
await Promise.all(Array.from({ length: CONCURRENCY }, worker));
const wallSeconds = (performance.now() - wallStart) / 1000;
await new Promise((resolve) => setTimeout(resolve, 3000));
await clickhouse("SYSTEM FLUSH LOGS");

latencies.sort((left, right) => left - right);
const percentile = (fraction: number) => latencies[Math.min(latencies.length - 1, Math.floor(latencies.length * fraction))];
const seriesQueries = await clickhouse(`
	SELECT count(), sum(read_rows), sum(query_duration_ms)
	FROM system.query_log
	WHERE type = 'QueryFinish' AND event_time >= toDateTime('${startedAt}') AND query_kind = 'Select'
		AND query LIKE '%FROM metric_series WHERE project_id = ''${projectId}''%'
	FORMAT TSV`);
const parts = await clickhouse(`
	SELECT count(), sum(rows)
	FROM system.part_log
	WHERE event_type = 'NewPart' AND database = currentDatabase() AND table = 'metric_series' AND event_time >= toDateTime('${startedAt}') FORMAT TSV`);
const stored = await clickhouse(`SELECT count(), uniqExact(fingerprint) FROM metric_series WHERE project_id = '${projectId}' FORMAT TSV`);
const [queryCount, readRows, queryMillis] = seriesQueries.split("\t");
const [partCount, partRows] = parts.split("\t");
const [seriesRows, seriesDistinct] = stored.split("\t");
console.log(JSON.stringify({
	projectId, requests: REQUESTS, failures, wallSeconds, requestsPerSecond: REQUESTS / wallSeconds,
	p50Millis: percentile(0.5), p95Millis: percentile(0.95),
	seriesQueryCount: Number(queryCount), seriesReadRows: Number(readRows), seriesQueryMillis: Number(queryMillis),
	newPartsMetricSeries: Number(partCount), newPartRows: Number(partRows), seriesRows: Number(seriesRows),
	distinctSeries: Number(seriesDistinct),
}));
