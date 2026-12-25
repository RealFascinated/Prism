import { mkdirSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";

/** What one fixture run reports: the k6 request count and latency, and the manifest and server figures the runner records. */
export interface RunFixture {
	requests: number;
	exitCode?: number;
	gitSha?: string;
	latency?: { med: number; p95: number; p99: number };
	serverSummary?: Record<string, { max: number }>;
}

/** A k6 trend metric as summary.json stores it. */
export function metric(values: Record<string, number>) {
	return { type: "trend", values };
}

/** Writes one run directory the way the runner leaves it: manifest, server stats and the level1 k6 summary. */
export function writeRun(directory: string, fixture: RunFixture): void {
	const { requests, exitCode = 0, gitSha = "bbb", latency = { med: 4, p95: 8, p99: 10 }, serverSummary = {} } = fixture;
	mkdirSync(directory, { recursive: true });
	writeFileSync(
		resolve(directory, "manifest.json"),
		JSON.stringify({
			gitSha,
			jvmFlags: [],
			machine: { cpuModel: "cpu", logicalCores: 1, memoryGigabytes: 1, kernel: "", bun: "", k6: "" },
			parameters: { size: "medium", smoke: false, durationSeconds: 10, stepSeconds: 30, rampSeconds: 1, extra: {} },
			k6ExitCode: exitCode,
		}),
	);
	writeFileSync(resolve(directory, "server-stats.json"), JSON.stringify({ summary: serverSummary, errors: [] }));
	writeFileSync(
		resolve(directory, "summary.json"),
		JSON.stringify({
			metrics: {
				"http_reqs{scenario:level1}": metric({ count: requests }),
				"http_req_duration{scenario:level1}": metric({ med: latency.med, "p(95)": latency.p95, "p(99)": latency.p99 }),
				"http_req_failed{scenario:level1}": metric({ rate: 0 }),
			},
		}),
	);
}
