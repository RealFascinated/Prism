import { describe, expect, test } from "bun:test";
import { mkdirSync, mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { resolve } from "node:path";
import { loadReport } from "./baseline.ts";

function metric(values: Record<string, number>) {
	return { type: "trend", values };
}

function writeRun(directory: string, exitCode: number): void {
	mkdirSync(directory, { recursive: true });
	const manifest = {
		gitSha: "abc",
		jvmFlags: [],
		machine: { cpuModel: "cpu", logicalCores: 1, memoryGigabytes: 1, kernel: "", bun: "", k6: "" },
		parameters: { size: "small", smoke: false, durationSeconds: 10, stepSeconds: 30, rampSeconds: 1, extra: {} },
		k6ExitCode: exitCode,
	};
	writeFileSync(resolve(directory, "manifest.json"), JSON.stringify(manifest));
	writeFileSync(resolve(directory, "server-stats.json"), JSON.stringify({ summary: { cpuPercent: { max: 50 } }, errors: [] }));
	writeFileSync(
		resolve(directory, "summary.json"),
		JSON.stringify({
			metrics: {
				"http_reqs{scenario:level1}": metric({ count: 100 }),
				"http_req_duration{scenario:level1}": metric({ med: 5, "p(95)": 9, "p(99)": 12 }),
				"http_req_failed{scenario:level1}": metric({ rate: 0 }),
			},
		}),
	);
}

describe("loadReport", () => {
	test("merges result directories and counts failed runs separately", () => {
		const first = mkdtempSync(resolve(tmpdir(), "baseline-a-"));
		const second = mkdtempSync(resolve(tmpdir(), "baseline-b-"));
		writeRun(resolve(first, "metadata", "medium", "run-1"), 0);
		writeRun(resolve(first, "metadata", "medium", "run-2"), 99);
		writeRun(resolve(second, "auth", "medium", "run-1"), 0);
		const report = loadReport([first, second]);
		expect(report.scenarios.map((scenario) => `${scenario.scenario}/${scenario.size}`)).toEqual(["metadata/medium", "auth/medium"]);
		expect(report.scenarios[0].runs).toBe(2);
		expect(report.scenarios[0].failedRuns).toBe(1);
		expect(report.gitSha).toBe("abc");
	});
});
