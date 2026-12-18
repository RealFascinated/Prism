import { describe, expect, test } from "bun:test";
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { resolve } from "node:path";
import type { AggregatedRow } from "./aggregate.ts";
import { compareReports, renderComparison, runCompare } from "./compare.ts";
import type { Report } from "./report.ts";

function spreadOf(value: number) {
	return { median: value, min: value, max: value };
}

function row(requestsPerSecond: number, p99: number, errorRate: number, eventsPerSecond?: number): AggregatedRow {
	return {
		scenario: "level1",
		tags: { step: "eps1000" },
		runs: 3,
		requestsPerSecond: spreadOf(requestsPerSecond),
		acceptedEventsPerSecond: eventsPerSecond === undefined ? undefined : spreadOf(eventsPerSecond),
		p50: spreadOf(p99 / 4),
		p95: spreadOf(p99 / 2),
		p99: spreadOf(p99),
		errorRate: spreadOf(errorRate),
	};
}

function report(sha: string, rows: AggregatedRow[], scenario = "ingest-batch"): Report {
	return {
		generatedAt: "now",
		gitSha: sha,
		machine: { cpuModel: "cpu", logicalCores: 1, memoryGigabytes: 1, kernel: "", bun: "", k6: "" },
		jvmFlags: [],
		scenarios: [{ scenario, size: "large", runs: 3, failedRuns: 0, rows, saturation: [], server: {}, samplingErrors: [] }],
	};
}

describe("compareReports", () => {
	test("pairs rows and computes percentage changes, using events/s for ingest rows", () => {
		const comparison = compareReports(report("aaa", [row(10, 400, 0.1, 1000)]), report("bbb", [row(20, 100, 0, 2000)]));
		expect(comparison.rows).toHaveLength(1);
		expect(comparison.rows[0].throughput.changePercent).toBe(100);
		expect(comparison.rows[0].throughputUnit).toBe("events/s");
		expect(comparison.rows[0].p99.changePercent).toBe(-75);
		expect(comparison.rows[0].errorRate.after).toBe(0);
	});

	test("leaves the change undefined when the before value is zero and lists unmatched rows", () => {
		const baseline = report("aaa", [row(10, 0, 0)]);
		const after = report("bbb", [row(10, 5, 0)], "metadata");
		const comparison = compareReports(baseline, after);
		expect(comparison.rows).toHaveLength(0);
		expect(comparison.onlyInBaseline).toHaveLength(1);
		expect(comparison.onlyInAfter).toHaveLength(1);
		const same = compareReports(baseline, report("bbb", [row(10, 5, 0)]));
		expect(same.rows[0].p99.changePercent).toBeUndefined();
		expect(renderComparison(same)).toContain("n/a");
	});
});

function writeRun(directory: string, requests: number): void {
	mkdirSync(directory, { recursive: true });
	writeFileSync(
		resolve(directory, "manifest.json"),
		JSON.stringify({
			gitSha: "bbb",
			jvmFlags: [],
			machine: { cpuModel: "cpu", logicalCores: 1, memoryGigabytes: 1, kernel: "", bun: "", k6: "" },
			parameters: { size: "medium", smoke: false, durationSeconds: 10, stepSeconds: 30, rampSeconds: 1, extra: {} },
			k6ExitCode: 0,
		}),
	);
	writeFileSync(resolve(directory, "server-stats.json"), JSON.stringify({ summary: {}, errors: [] }));
	const metric = (values: Record<string, number>) => ({ type: "trend", values });
	writeFileSync(
		resolve(directory, "summary.json"),
		JSON.stringify({
			metrics: {
				"http_reqs{scenario:level1}": metric({ count: requests }),
				"http_req_duration{scenario:level1}": metric({ med: 4, "p(95)": 8, "p(99)": 10 }),
				"http_req_failed{scenario:level1}": metric({ rate: 0 }),
			},
		}),
	);
}

describe("runCompare", () => {
	test("compares two directories of result directories and writes the four files", () => {
		const baselineDirectory = mkdtempSync(resolve(tmpdir(), "compare-base-"));
		const afterDirectory = mkdtempSync(resolve(tmpdir(), "compare-after-"));
		const outputDirectory = mkdtempSync(resolve(tmpdir(), "compare-out-"));
		writeRun(resolve(baselineDirectory, "20260101T000000Z", "metadata", "medium", "run-1"), 100);
		writeRun(resolve(afterDirectory, "20260102T000000Z", "metadata", "medium", "run-1"), 200);
		const comparison = runCompare(baselineDirectory, afterDirectory, outputDirectory);
		expect(comparison.rows).toHaveLength(1);
		expect(comparison.rows[0].throughput.before).toBe(10);
		expect(comparison.rows[0].throughput.after).toBe(20);
		expect(comparison.rows[0].throughput.changePercent).toBe(100);
		for (const name of ["after.json", "after.md", "compare.json", "compare.md"]) {
			expect(readFileSync(resolve(outputDirectory, name), "utf8").length).toBeGreaterThan(0);
		}
	});
});
