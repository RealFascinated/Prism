import { describe, expect, test } from "bun:test";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { resolve } from "node:path";
import { loadReport } from "./baseline.ts";
import { writeRun } from "./test-support.ts";

const RUN = { requests: 100, gitSha: "abc", latency: { med: 5, p95: 9, p99: 12 }, serverSummary: { cpuPercent: { max: 50 } } };

describe("loadReport", () => {
	test("merges result directories and counts failed runs separately", () => {
		const first = mkdtempSync(resolve(tmpdir(), "baseline-a-"));
		const second = mkdtempSync(resolve(tmpdir(), "baseline-b-"));
		writeRun(resolve(first, "metadata", "medium", "run-1"), { ...RUN, exitCode: 0 });
		writeRun(resolve(first, "metadata", "medium", "run-2"), { ...RUN, exitCode: 99 });
		writeRun(resolve(second, "auth", "medium", "run-1"), { ...RUN, exitCode: 0 });
		const report = loadReport([first, second]);
		expect(report.scenarios.map((scenario) => `${scenario.scenario}/${scenario.size}`)).toEqual(["metadata/medium", "auth/medium"]);
		expect(report.scenarios[0].runs).toBe(2);
		expect(report.scenarios[0].failedRuns).toBe(1);
		expect(report.gitSha).toBe("abc");
	});
});
