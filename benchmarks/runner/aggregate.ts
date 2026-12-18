import { SATURATION_MAX_ERROR_RATE, SATURATION_MIN_ACHIEVED, SATURATION_P99_MS } from "./config.ts";

/** The shape of one metric in the k6 end-of-test data (k6 2.x `handleSummary` input). */
interface K6Metric {
	type: string;
	values: Record<string, number>;
}

export interface K6Summary {
	metrics: Record<string, K6Metric>;
}

/** Latency, throughput and error numbers for one scenario and tag combination in one run. */
export interface Row {
	scenario: string;
	/** The tags other than `scenario`, e.g. `query: count_auto.24h` or `step: eps20000`. */
	tags: Record<string, string>;
	requests: number;
	requestsPerSecond: number;
	/** Events the server accepted, per second; ingest scenarios only. */
	acceptedEventsPerSecond?: number;
	/** Events the server rejected as invalid inside 200 responses, per second; ingest scenarios only. */
	rejectedEventsPerSecond?: number;
	/** Events whose request failed without a valid 200 response, per second; ingest scenarios only. */
	failedEventsPerSecond?: number;
	p50: number;
	p95: number;
	p99: number;
	errorRate: number;
}

const SUBMETRIC = /^([a-z_0-9]+)\{(.+)\}$/;

function parseTags(selector: string): Record<string, string> {
	const tags: Record<string, string> = {};
	for (const pair of selector.split(",")) {
		const separator = pair.indexOf(":");
		tags[pair.slice(0, separator)] = pair.slice(separator + 1);
	}
	return tags;
}

/** Returns a k6 metric the row needs; a missing one fails the run rather than reporting a fake 0. */
function requireMetric(metrics: Record<string, K6Metric>, name: string, selector: string): K6Metric {
	const metric = metrics[name];
	if (!metric) {
		throw new Error(`k6 summary for {${selector}} has no ${name} metric`);
	}
	return metric;
}

/** The identity of a row inside a scenario: its scenario and its other tags in a stable order. */
export function rowKey(row: Pick<Row, "scenario" | "tags">): string {
	const tags = Object.entries(row.tags).sort(([left], [right]) => left.localeCompare(right));
	return [row.scenario, ...tags.map(([name, value]) => `${name}=${value}`)].join(" ");
}

/**
 * Turns the tagged sub-metrics of a k6 summary into rows. A row exists wherever `http_reqs` has a sub-metric with a
 * `scenario` tag and at least one request; `windowSeconds` is how long that tag combination received traffic.
 */
export function extractRows(summary: K6Summary, windowSeconds: number): Row[] {
	const bySelector = new Map<string, Record<string, K6Metric>>();
	for (const [name, metric] of Object.entries(summary.metrics)) {
		const match = SUBMETRIC.exec(name);
		if (!match) {
			continue;
		}
		const group = bySelector.get(match[2]) ?? {};
		group[match[1]] = metric;
		bySelector.set(match[2], group);
	}
	const rows: Row[] = [];
	for (const [selector, metrics] of bySelector) {
		const tags = parseTags(selector);
		const requestsMetric = metrics.http_reqs;
		if (!tags.scenario || !requestsMetric || requestsMetric.values.count === 0 || !metrics.http_req_duration) {
			continue;
		}
		const { scenario, ...otherTags } = tags;
		const requests = requestsMetric.values.count;
		const duration = metrics.http_req_duration.values;
		const row: Row = {
			scenario,
			tags: otherTags,
			requests,
			requestsPerSecond: requests / windowSeconds,
			p50: duration.med,
			p95: duration["p(95)"],
			p99: duration["p(99)"],
			errorRate: requireMetric(metrics, "http_req_failed", selector).values.rate,
		};
		if (metrics.events_accepted) {
			const accepted = metrics.events_accepted.values.count;
			const rejected = requireMetric(metrics, "events_rejected", selector).values.count;
			const failed = requireMetric(metrics, "events_failed", selector).values.count;
			row.acceptedEventsPerSecond = accepted / windowSeconds;
			row.rejectedEventsPerSecond = rejected / windowSeconds;
			row.failedEventsPerSecond = failed / windowSeconds;
		}
		rows.push(row);
	}
	return rows.sort((left, right) => rowKey(left).localeCompare(rowKey(right), undefined, { numeric: true }));
}

const EVENT_COUNTERS = [
	"events_accepted",
	"events_rejected",
	"events_rejected_actor_context",
	"events_rejected_unexpected",
	"events_failed",
] as const;

/** Accepted, rejected and failed event counts for one k6 run, from its untagged counters or tagged sub-metrics. */
export interface RunEventCounts {
	accepted: number;
	rejected: number;
	rejectedActorContext: number;
	rejectedUnexpected: number;
	failed: number;
}

function hasCounter(metrics: Record<string, K6Metric>, name: string): boolean {
	return metrics[name] !== undefined || Object.keys(metrics).some((key) => key.startsWith(`${name}{`));
}

function counterCount(metrics: Record<string, K6Metric>, name: string): number {
	const base = metrics[name];
	if (base && typeof base.values.count === "number") {
		return base.values.count;
	}
	let total = 0;
	for (const [key, metric] of Object.entries(metrics)) {
		if (key.startsWith(`${name}{`) && typeof metric.values.count === "number") {
			total += metric.values.count;
		}
	}
	return total;
}

/** Totals the ingest event counters of one run; undefined when the summary has no event counters at all. */
export function extractEventCounts(summary: K6Summary): RunEventCounts | undefined {
	const metrics = summary.metrics;
	if (!EVENT_COUNTERS.every((name) => hasCounter(metrics, name))) {
		return undefined;
	}
	return {
		accepted: counterCount(metrics, "events_accepted"),
		rejected: counterCount(metrics, "events_rejected"),
		rejectedActorContext: counterCount(metrics, "events_rejected_actor_context"),
		rejectedUnexpected: counterCount(metrics, "events_rejected_unexpected"),
		failed: counterCount(metrics, "events_failed"),
	};
}

/** Why an ingest run must fail loudly, or undefined when its event counts are clean. */
export function ingestFailureReason(events: RunEventCounts | undefined, expectsEventCounters: boolean): string | undefined {
	if (expectsEventCounters && !events) {
		return "k6 summary has no event counters";
	}
	if (events && events.rejectedUnexpected > 0) {
		return `rejected ${events.rejectedUnexpected} event(s): ${events.rejected} rejected, ${events.rejectedActorContext} invalid_actor_context, ${events.failed} failed`;
	}
	return undefined;
}

export interface Spread {
	median: number;
	min: number;
	max: number;
}

/** Median, minimum and maximum of the values; the median of an even count is the mean of the middle two. */
export function spread(values: number[]): Spread {
	if (values.length === 0) {
		throw new Error("spread needs at least one value");
	}
	const sorted = [...values].sort((left, right) => left - right);
	const middle = Math.floor(sorted.length / 2);
	const median = sorted.length % 2 === 1 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
	return { median, min: sorted[0], max: sorted[sorted.length - 1] };
}

export interface AggregatedRow {
	scenario: string;
	tags: Record<string, string>;
	runs: number;
	requestsPerSecond: Spread;
	acceptedEventsPerSecond?: Spread;
	rejectedEventsPerSecond?: Spread;
	failedEventsPerSecond?: Spread;
	p50: Spread;
	p95: Spread;
	p99: Spread;
	errorRate: Spread;
}

/** Combines the same row across runs; a row missing from some runs is aggregated over the runs that have it. */
export function aggregateRuns(runs: Row[][]): AggregatedRow[] {
	const grouped = new Map<string, Row[]>();
	for (const run of runs) {
		for (const row of run) {
			const key = rowKey(row);
			grouped.set(key, [...(grouped.get(key) ?? []), row]);
		}
	}
	const aggregated: AggregatedRow[] = [];
	for (const rows of grouped.values()) {
		const withEvents = rows.filter((row) => row.acceptedEventsPerSecond !== undefined);
		aggregated.push({
			scenario: rows[0].scenario,
			tags: rows[0].tags,
			runs: rows.length,
			requestsPerSecond: spread(rows.map((row) => row.requestsPerSecond)),
			acceptedEventsPerSecond:
				withEvents.length > 0 ? spread(withEvents.map((row) => row.acceptedEventsPerSecond as number)) : undefined,
			rejectedEventsPerSecond:
				withEvents.length > 0 ? spread(withEvents.map((row) => row.rejectedEventsPerSecond as number)) : undefined,
			failedEventsPerSecond:
				withEvents.length > 0 ? spread(withEvents.map((row) => row.failedEventsPerSecond as number)) : undefined,
			p50: spread(rows.map((row) => row.p50)),
			p95: spread(rows.map((row) => row.p95)),
			p99: spread(rows.map((row) => row.p99)),
			errorRate: spread(rows.map((row) => row.errorRate)),
		});
	}
	return aggregated.sort((left, right) => rowKey(left).localeCompare(rowKey(right), undefined, { numeric: true }));
}

/** Parses a ladder step tag (`eps20000`) into its target events per second. */
export function targetEventsPerSecond(step: string): number {
	return Number(step.replace("eps", ""));
}

export interface Saturation {
	scenario: string;
	/** Highest step that held the limits, or undefined when even the first step broke them. */
	sustained?: { step: string; requestsPerSecond: number; acceptedEventsPerSecond: number; p99: number };
	/** First step that broke a limit, or undefined when every step held. */
	firstFailingStep?: string;
}

function stepHolds(row: AggregatedRow): boolean {
	const target = targetEventsPerSecond(row.tags.step);
	return (
		row.p99.median < SATURATION_P99_MS &&
		row.errorRate.median < SATURATION_MAX_ERROR_RATE &&
		(row.acceptedEventsPerSecond?.median ?? 0) +
			(row.rejectedEventsPerSecond?.median ?? 0) +
			(row.failedEventsPerSecond?.median ?? 0) >=
			target * SATURATION_MIN_ACHIEVED
	);
}

/**
 * Finds, per ladder scenario, the highest step that kept p99 under the limit, the error rate under the limit and the
 * load generator at the target rate. Steps after the first failing one are ignored: a recovery at higher load is
 * noise, not capacity.
 */
export function findSaturation(rows: AggregatedRow[]): Saturation[] {
	const byScenario = new Map<string, AggregatedRow[]>();
	for (const row of rows.filter((candidate) => candidate.tags.step !== undefined)) {
		byScenario.set(row.scenario, [...(byScenario.get(row.scenario) ?? []), row]);
	}
	const results: Saturation[] = [];
	for (const [scenario, steps] of byScenario) {
		steps.sort((left, right) => targetEventsPerSecond(left.tags.step) - targetEventsPerSecond(right.tags.step));
		const saturation: Saturation = { scenario };
		for (const step of steps) {
			if (!stepHolds(step)) {
				saturation.firstFailingStep = step.tags.step;
				break;
			}
			saturation.sustained = {
				step: step.tags.step,
				requestsPerSecond: step.requestsPerSecond.median,
				acceptedEventsPerSecond: step.acceptedEventsPerSecond?.median ?? 0,
				p99: step.p99.median,
			};
		}
		results.push(saturation);
	}
	return results;
}
