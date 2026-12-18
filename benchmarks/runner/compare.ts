import { readdirSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { rowKey, type AggregatedRow } from "./aggregate.ts";
import { loadReport } from "./baseline.ts";
import { RESULTS_DIRECTORY } from "./config.ts";
import type { Report } from "./report.ts";
import { renderMarkdown } from "./report.ts";

export interface MetricChange {
	before: number;
	after: number;
	/** Relative change in percent; undefined when the before value is zero. */
	changePercent?: number;
}

export interface RowComparison {
	scenario: string;
	size: string;
	row: string;
	throughput: MetricChange;
	/** Events per second for ingest rows, requests per second for every other row. */
	throughputUnit: "events/s" | "req/s";
	p50: MetricChange;
	p95: MetricChange;
	p99: MetricChange;
	errorRate: MetricChange;
}

export interface Comparison {
	baselineSha: string;
	afterSha: string;
	rows: RowComparison[];
	/** Rows present on only one side, as `scenario/size row`. */
	onlyInBaseline: string[];
	onlyInAfter: string[];
}

function change(before: number, after: number): MetricChange {
	return { before, after, changePercent: before === 0 ? undefined : ((after - before) / before) * 100 };
}

function throughputOf(row: AggregatedRow): number {
	return (row.acceptedEventsPerSecond ?? row.requestsPerSecond).median;
}

function indexRows(report: Report): Map<string, { scenario: string; size: string; row: AggregatedRow }> {
	const index = new Map<string, { scenario: string; size: string; row: AggregatedRow }>();
	for (const scenario of report.scenarios) {
		for (const row of scenario.rows) {
			index.set(`${scenario.scenario}/${scenario.size} ${rowKey(row)}`, { scenario: scenario.scenario, size: scenario.size, row });
		}
	}
	return index;
}

/** Pairs every row of the two reports by scenario, size and tags and computes the median change of each figure. */
export function compareReports(baseline: Report, after: Report): Comparison {
	const before = indexRows(baseline);
	const later = indexRows(after);
	const rows: RowComparison[] = [];
	for (const [key, entry] of before) {
		const match = later.get(key);
		if (!match) {
			continue;
		}
		rows.push({
			scenario: entry.scenario,
			size: entry.size,
			row: rowKey(entry.row).slice(entry.row.scenario.length).trim() || entry.row.scenario,
			throughput: change(throughputOf(entry.row), throughputOf(match.row)),
			throughputUnit: entry.row.acceptedEventsPerSecond ? "events/s" : "req/s",
			p50: change(entry.row.p50.median, match.row.p50.median),
			p95: change(entry.row.p95.median, match.row.p95.median),
			p99: change(entry.row.p99.median, match.row.p99.median),
			errorRate: change(entry.row.errorRate.median, match.row.errorRate.median),
		});
	}
	return {
		baselineSha: baseline.gitSha,
		afterSha: after.gitSha,
		rows,
		onlyInBaseline: [...before.keys()].filter((key) => !later.has(key)),
		onlyInAfter: [...later.keys()].filter((key) => !before.has(key)),
	};
}

function format(value: number): string {
	return Math.abs(value) >= 100 ? Math.round(value).toLocaleString("en-US") : value.toFixed(1);
}

function cell(metric: MetricChange): string {
	const delta = metric.changePercent === undefined ? "n/a" : `${metric.changePercent >= 0 ? "+" : ""}${metric.changePercent.toFixed(1)}%`;
	return `${format(metric.before)} → ${format(metric.after)} (${delta})`;
}

function errorCell(metric: MetricChange): string {
	return `${(metric.before * 100).toFixed(2)}% → ${(metric.after * 100).toFixed(2)}%`;
}

/** Renders the comparison as one Markdown table per scenario and size. */
export function renderComparison(comparison: Comparison): string {
	const lines = [
		"# Before and after",
		"",
		`Baseline commit \`${comparison.baselineSha.slice(0, 10)}\`, after commit \`${comparison.afterSha.slice(0, 10)}\`. Every figure is the median over the runs; the percentage is the change from before to after.`,
		"",
	];
	const groups = [...new Set(comparison.rows.map((row) => `${row.scenario}/${row.size}`))];
	for (const group of groups) {
		lines.push(`## ${group}`, "", "| row | throughput | p50 ms | p95 ms | p99 ms | errors |", "| --- | --- | --- | --- | --- | --- |");
		for (const row of comparison.rows.filter((candidate) => `${candidate.scenario}/${candidate.size}` === group)) {
			lines.push(`| ${row.row} | ${cell(row.throughput)} ${row.throughputUnit} | ${cell(row.p50)} | ${cell(row.p95)} | ${cell(row.p99)} | ${errorCell(row.errorRate)} |`);
		}
		lines.push("");
	}
	if (comparison.onlyInBaseline.length > 0) {
		lines.push("Only in the baseline:", ...comparison.onlyInBaseline.map((key) => `- ${key}`), "");
	}
	if (comparison.onlyInAfter.length > 0) {
		lines.push("Only after:", ...comparison.onlyInAfter.map((key) => `- ${key}`), "");
	}
	return lines.join("\n");
}

/** The result directories directly inside `afterDirectory`. */
export function resultDirectoriesIn(afterDirectory: string): string[] {
	return readdirSync(afterDirectory, { withFileTypes: true })
		.filter((entry) => entry.isDirectory())
		.map((entry) => resolve(afterDirectory, entry.name))
		.sort();
}

/**
 * Compares two builds: `baselineDirectory` and `afterDirectory` each hold the timestamped result directories of one
 * build. Writes `after.json`, `after.md`, `compare.json` and `compare.md` into `outputDirectory`.
 */
export function runCompare(baselineDirectory: string, afterDirectory: string, outputDirectory: string): Comparison {
	const baseline = loadReport(resultDirectoriesIn(baselineDirectory));
	const after = loadReport(resultDirectoriesIn(afterDirectory));
	const comparison = compareReports(baseline, after);
	writeFileSync(resolve(outputDirectory, "after.json"), JSON.stringify(after, null, 2));
	writeFileSync(resolve(outputDirectory, "after.md"), renderMarkdown(after));
	writeFileSync(resolve(outputDirectory, "compare.json"), JSON.stringify(comparison, null, 2));
	writeFileSync(resolve(outputDirectory, "compare.md"), renderComparison(comparison));
	return comparison;
}

if (import.meta.main) {
	const [baselineDirectory, afterDirectory] = process.argv.slice(2).filter((argument) => argument !== "--");
	if (!baselineDirectory || !afterDirectory) {
		throw new Error("usage: bun run compare -- <baseline directory> <after directory>");
	}
	const comparison = runCompare(resolve(baselineDirectory), resolve(afterDirectory), RESULTS_DIRECTORY);
	console.log(`${comparison.rows.length} rows compared`);
}
