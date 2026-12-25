import {
	aggregateRuns,
	findSaturation,
	spread,
	type AggregatedRow,
	type Row,
	type RunEventCounts,
	type Saturation,
	type Spread,
} from "./aggregate.ts";
import { SATURATION_MAX_ERROR_RATE, SATURATION_MIN_ACHIEVED, SATURATION_P99_MS } from "./config.ts";
import { aggregateClickhouse, type ClickhouseStats } from "./clickhouse-stats.ts";
import type { RunManifest } from "./manifest.ts";
import type { ServerStats } from "./server-stats.ts";

interface RunReport {
	run: number;
	ok: boolean;
	failureReason?: string;
	events?: RunEventCounts;
}

export interface ScenarioReport {
	scenario: string;
	size: string;
	runs: number;
	failedRuns: number;
	runDetails?: RunReport[];
	rows: AggregatedRow[];
	saturation: Saturation[];
	server: Record<string, Spread>;
	gcCycles?: Spread;
	/** ClickHouse figures of the runs' windows, flat names from `flattenClickhouseStats`. */
	clickhouse: Record<string, Spread>;
	samplingErrors: string[];
}

export interface Report {
	generatedAt: string;
	gitSha: string;
	machine: RunManifest["machine"];
	jvmFlags: string[];
	scenarios: ScenarioReport[];
}

/** The run-level report: the scenario reports plus the environment of the manifest they ran under. */
export function buildReport(scenarios: ScenarioReport[], manifest: RunManifest): Report {
	return {
		generatedAt: new Date().toISOString(),
		gitSha: manifest.gitSha,
		machine: manifest.machine,
		jvmFlags: manifest.jvmFlags,
		scenarios,
	};
}

/** Server-side numbers of several runs: the median of each run's value, with the spread across runs. */
function aggregateServerStats(runs: ServerStats[]): Pick<ScenarioReport, "server" | "gcCycles" | "samplingErrors"> {
	const names = new Set(runs.flatMap((run) => Object.keys(run.summary)));
	const server: Record<string, Spread> = {};
	for (const name of names) {
		const maxima = runs.filter((run) => run.summary[name]).map((run) => run.summary[name].max);
		server[name] = spread(maxima);
	}
	const gcValues = runs.map((run) => run.gcCycles).filter((value): value is number => value !== undefined);
	return {
		server,
		gcCycles: gcValues.length > 0 ? spread(gcValues) : undefined,
		samplingErrors: [...new Set(runs.flatMap((run) => run.errors))],
	};
}

/** One scenario execution as the report needs it: its result rows, server stats and whether k6 finished cleanly. */
export interface RunOutcome {
	rows: Row[];
	stats: ServerStats;
	/** Absent for result directories written before ClickHouse stats existed. */
	clickhouse?: ClickhouseStats;
	ok: boolean;
	run?: number;
	events?: RunEventCounts;
	failureReason?: string;
}

/** Aggregates the runs of one scenario and size; failed runs are counted but excluded from the figures. */
export function buildScenarioReport(scenario: string, size: string, outcomes: RunOutcome[]): ScenarioReport {
	const rows = aggregateRuns(outcomes.filter((outcome) => outcome.ok).map((outcome) => outcome.rows));
	const server = aggregateServerStats(outcomes.map((outcome) => outcome.stats));
	const clickhouseRuns = outcomes.flatMap((outcome) => (outcome.clickhouse ? [outcome.clickhouse] : []));
	const clickhouseErrors = clickhouseRuns.flatMap((run) => run.errors);
	return {
		scenario,
		size,
		runs: outcomes.length,
		failedRuns: outcomes.filter((outcome) => !outcome.ok).length,
		runDetails: outcomes.map((outcome, index) => ({
			run: outcome.run ?? index + 1,
			ok: outcome.ok,
			failureReason: outcome.failureReason,
			events: outcome.events,
		})),
		rows,
		saturation: findSaturation(rows),
		...server,
		clickhouse: aggregateClickhouse(clickhouseRuns),
		samplingErrors: [...new Set([...server.samplingErrors, ...clickhouseErrors])],
	};
}

/** The ClickHouse figures a scenario report shows, in the order of the table. */
const CLICKHOUSE_FIGURE_ORDER = ["queries.Select", "queries.Insert", "asyncInserts", "parts", "tables"];

function clickhouseLines(report: ScenarioReport): string[] {
	const names = Object.keys(report.clickhouse).sort((left, right) => {
		const rank = (name: string): number => CLICKHOUSE_FIGURE_ORDER.findIndex((prefix) => name.startsWith(prefix));
		return rank(left) - rank(right) || left.localeCompare(right);
	});
	if (names.length === 0) {
		return [];
	}
	const lines = ["| ClickHouse figure | median (min-max) |", "| --- | ---: |"];
	for (const name of names) {
		lines.push(`| ${name} | ${withRange(report.clickhouse[name])} |`);
	}
	return ["", ...lines, ""];
}

function number(value: number, digits = 1): string {
	if (!Number.isFinite(value)) {
		return "-";
	}
	return Math.abs(value) >= 1000 ? Math.round(value).toLocaleString("en-US") : value.toFixed(digits);
}

function withRange(value: Spread, digits = 1): string {
	return value.min === value.max ? number(value.median, digits) : `${number(value.median, digits)} (${number(value.min, digits)}-${number(value.max, digits)})`;
}

function percent(value: Spread): string {
	return `${(value.median * 100).toFixed(2)}%`;
}

function label(row: AggregatedRow): string {
	const tags = Object.values(row.tags);
	return tags.length > 0 ? tags.join(" ") : row.scenario;
}

function table(rows: AggregatedRow[], withEvents: boolean): string[] {
	const header = ["row", "req/s", ...(withEvents ? ["accepted/s", "rejected/s", "failed/s"] : []), "p50 ms", "p95 ms", "p99 ms", "errors"];
	const lines = [`| ${header.join(" | ")} |`, `| ${header.map((_, index) => (index === 0 ? "---" : "---:")).join(" | ")} |`];
	for (const row of rows) {
		const zero = { median: 0, min: 0, max: 0 };
		const cells = [
			label(row),
			withRange(row.requestsPerSecond),
			...(withEvents ? [withRange(row.acceptedEventsPerSecond ?? zero), withRange(row.rejectedEventsPerSecond ?? zero), withRange(row.failedEventsPerSecond ?? zero)] : []),
			withRange(row.p50),
			withRange(row.p95),
			withRange(row.p99),
			percent(row.errorRate),
		];
		lines.push(`| ${cells.join(" | ")} |`);
	}
	return lines;
}

function saturationLines(saturation: Saturation[]): string[] {
	if (saturation.length === 0) {
		return [];
	}
	const lines = [
		`Saturation (p99 < ${SATURATION_P99_MS} ms, errors < ${SATURATION_MAX_ERROR_RATE * 100}%, at least ${SATURATION_MIN_ACHIEVED * 100}% of the target rate reached):`,
		"",
		"| scenario | max sustained step | req/s | accepted/s | p99 ms | first failing step |",
		"| --- | --- | ---: | ---: | ---: | --- |",
	];
	for (const entry of saturation) {
		const sustained = entry.sustained;
		lines.push(
			`| ${entry.scenario} | ${sustained?.step ?? "none"} | ${sustained ? number(sustained.requestsPerSecond) : "-"} | ${sustained ? number(sustained.acceptedEventsPerSecond) : "-"} | ${sustained ? number(sustained.p99) : "-"} | ${entry.firstFailingStep ?? "none"} |`,
		);
	}
	return [...lines, ""];
}

function serverLines(report: ScenarioReport): string[] {
	const entries = Object.entries(report.server).map(([name, value]) => `${name} ${number(value.median)}`);
	if (report.gcCycles) {
		entries.push(`gcCycles ${number(report.gcCycles.median, 0)}`);
	}
	const lines = entries.length > 0 ? [`Server (peak per run, median of runs): ${entries.join(", ")}`, ""] : [];
	if (report.samplingErrors.length > 0) {
		lines.push(`Sampling errors: ${report.samplingErrors.join("; ")}`, "");
	}
	return lines;
}

function runDetailsLines(report: ScenarioReport): string[] {
	const details = report.runDetails ?? [];
	if (!details.some((detail) => detail.events || detail.failureReason)) {
		return [];
	}
	const lines = [
		"| run | status | accepted | rejected | invalid_actor_context | failed |",
		"| ---: | --- | ---: | ---: | ---: | ---: |",
	];
	for (const detail of details) {
		const status = detail.failureReason ? `failed: ${detail.failureReason}` : detail.ok ? "ok" : "failed";
		const events = detail.events;
		lines.push(
			`| ${detail.run} | ${status} | ${events ? events.accepted : "-"} | ${events ? events.rejected : "-"} | ${events ? events.rejectedActorContext : "-"} | ${events ? events.failed : "-"} |`,
		);
	}
	return [...lines, ""];
}

/** Renders the report as Markdown: one section per scenario and size, one table per k6 scenario inside it. */
export function renderMarkdown(report: Report): string {
	const lines = [
		"# Benchmark report",
		"",
		`Generated ${report.generatedAt}, commit \`${report.gitSha.slice(0, 10)}\`, ${report.machine.cpuModel} (${report.machine.logicalCores} threads, ${report.machine.memoryGigabytes} GiB), ${report.machine.k6}.`,
		`JVM flags: \`${report.jvmFlags.join(" ")}\``,
		"",
		"Values are the median across runs, with the min-max range in parentheses when runs differ.",
		"",
	];
	for (const scenario of report.scenarios) {
		const failed = scenario.failedRuns > 0 ? `, ${scenario.failedRuns} failed` : "";
		lines.push(`## ${scenario.scenario} (${scenario.size}, ${scenario.runs} runs${failed})`, "");
		lines.push(...runDetailsLines(scenario), ...saturationLines(scenario.saturation), ...serverLines(scenario), ...clickhouseLines(scenario));
		const withEvents = scenario.rows.some((row) => row.acceptedEventsPerSecond !== undefined);
		const groups = [...new Set(scenario.rows.map((row) => row.scenario))];
		for (const group of groups) {
			lines.push(`### ${group}`, "", ...table(scenario.rows.filter((row) => row.scenario === group), withEvents), "");
		}
	}
	return lines.join("\n");
}
