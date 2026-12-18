import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { extractEventCounts, extractRows, ingestFailureReason, type K6Summary, type Row } from "./aggregate.ts";
import { parametersFor, parseArguments, USAGE, type BenchArguments } from "./arguments.ts";
import { API_URL, K6_BINARY, RESULTS_DIRECTORY, SEED_FILE } from "./config.ts";
import { collectClickhouseStats, type ClickhouseStats } from "./clickhouse-stats.ts";
import { startRecording, stopRecording } from "./jfr.ts";
import { runK6 } from "./k6.ts";
import { buildManifest, type RunManifest } from "./manifest.ts";
import { buildScenarioReport, renderMarkdown, type Report, type ScenarioReport } from "./report.ts";
import { ingestsEvents, resolveTargets, sizesFor, windowSeconds, type ScenarioDefinition } from "./scenarios.ts";
import { ServerSampler, type ServerStats } from "./server-stats.ts";
import type { ProjectSize } from "../seed/config.ts";
import type { SeedFile } from "../seed/seed-file.ts";

function log(message: string): void {
	console.log(`[bench ${new Date().toISOString().slice(11, 19)}] ${message}`);
}

/** UTC timestamp usable in a directory name, e.g. 20261209T203015Z. */
function timestamp(): string {
	return new Date().toISOString().replace(/[-:]/g, "").replace(/\.\d+/, "");
}

async function assertReady(): Promise<SeedFile> {
	if (!existsSync(K6_BINARY)) {
		throw new Error(`k6 is missing at ${K6_BINARY}; see benchmarks/README.md`);
	}
	if (!existsSync(SEED_FILE)) {
		throw new Error(`no seed file at ${SEED_FILE}; run benchmarks/scripts/seed.sh`);
	}
	const health = await fetch(`${API_URL}/actuator/health`).catch(() => undefined);
	if (!health?.ok) {
		throw new Error(`the bench backend is not healthy at ${API_URL}; run benchmarks/scripts/up.sh`);
	}
	return JSON.parse(readFileSync(SEED_FILE, "utf8")) as SeedFile;
}

interface RunResult {
	rows: Row[];
	stats: ServerStats;
	clickhouse: ClickhouseStats;
	manifest: RunManifest;
	ok: boolean;
}

async function executeRun(
	definition: ScenarioDefinition,
	size: ProjectSize,
	runNumber: number,
	given: BenchArguments,
	seed: SeedFile,
	scenarioDirectory: string,
): Promise<RunResult> {
	const directory = resolve(scenarioDirectory, `run-${runNumber}`);
	mkdirSync(directory, { recursive: true });
	const parameters = parametersFor(definition, size, given);
	const summaryFile = resolve(directory, "summary.json");
	const manifest = await buildManifest(definition.name, runNumber, parameters, given.profile, seed, K6_BINARY, given.label);
	const sampler = new ServerSampler();
	if (given.profile) {
		await startRecording();
	}
	const windowStart = new Date();
	sampler.start();
	manifest.k6ExitCode = await runK6(definition.script, parameters, summaryFile, resolve(directory, "k6.log"));
	const stats = await sampler.stop();
	const clickhouse = await collectClickhouseStats({ start: windowStart, end: new Date() });
	manifest.finishedAt = new Date().toISOString();
	if (given.profile) {
		await stopRecording(resolve(directory, "profile.jfr"));
	}
	const summary = existsSync(summaryFile) ? (JSON.parse(readFileSync(summaryFile, "utf8")) as K6Summary) : undefined;
	const events = summary ? extractEventCounts(summary) : undefined;
	manifest.events = events;
	if (manifest.k6ExitCode !== 0) {
		manifest.failureReason = `k6 exit ${manifest.k6ExitCode}`;
	} else if (!summary) {
		manifest.failureReason = "k6 wrote no summary";
	} else {
		manifest.failureReason = ingestFailureReason(events, ingestsEvents(definition));
	}
	writeFileSync(resolve(directory, "manifest.json"), JSON.stringify(manifest, null, 2));
	writeFileSync(resolve(directory, "server-stats.json"), JSON.stringify(stats, null, 2));
	writeFileSync(resolve(directory, "clickhouse-stats.json"), JSON.stringify(clickhouse, null, 2));
	const ok = manifest.failureReason === undefined;
	const rows = ok && summary ? extractRows(summary, windowSeconds(definition, parameters)) : [];
	return { rows, stats, clickhouse, manifest, ok };
}

async function main(): Promise<void> {
	const given = parseArguments(process.argv.slice(2));
	const targets = resolveTargets(given.target);
	const seed = await assertReady();
	const resultsDirectory = resolve(RESULTS_DIRECTORY, timestamp());
	mkdirSync(resultsDirectory, { recursive: true });
	log(`results in ${resultsDirectory}`);

	const scenarioReports: ScenarioReport[] = [];
	let lastManifest: RunManifest | undefined;
	for (const definition of targets) {
		for (const size of sizesFor(definition, given.sizes)) {
			const scenarioDirectory = resolve(resultsDirectory, definition.name, size);
			const results: RunResult[] = [];
			for (let runNumber = 1; runNumber <= given.runs; runNumber++) {
				if (results.length > 0 || scenarioReports.length > 0) {
					log(`cooling down ${given.cooldownSeconds}s`);
					await Bun.sleep(given.cooldownSeconds * 1000);
				}
				log(`${definition.name} ${size} run ${runNumber}/${given.runs}${given.profile ? " (JFR)" : ""}`);
				const result = await executeRun(definition, size, runNumber, given, seed, scenarioDirectory);
				if (result.ok) {
					const events = result.manifest.events;
					log(
						events
							? `  done, ${events.accepted} accepted, ${events.rejected} rejected (${events.rejectedActorContext} invalid_actor_context), ${events.failed} failed, ${result.rows.length} result rows`
							: `  done, ${result.rows.length} result rows`,
					);
				} else {
					const reason = result.manifest.failureReason ?? `k6 exit ${result.manifest.k6ExitCode}`;
					console.error(`[bench] ${definition.name} ${size} run ${runNumber} FAILED: ${reason}; see ${resolve(scenarioDirectory, `run-${runNumber}`, "k6.log")}`);
				}
				results.push(result);
				lastManifest = result.manifest;
			}
			scenarioReports.push(
				buildScenarioReport(
					definition.name,
					size,
					results.map((result) => ({
						rows: result.rows,
						stats: result.stats,
						clickhouse: result.clickhouse,
						ok: result.ok,
						run: result.manifest.run,
						events: result.manifest.events,
						failureReason: result.manifest.failureReason,
					})),
				),
			);
		}
	}

	const report: Report = {
		generatedAt: new Date().toISOString(),
		gitSha: lastManifest?.gitSha ?? "unknown",
		machine: lastManifest?.machine ?? { cpuModel: "unknown", logicalCores: 0, memoryGigabytes: 0, kernel: "", bun: "", k6: "" },
		jvmFlags: lastManifest?.jvmFlags ?? [],
		scenarios: scenarioReports,
	};
	writeFileSync(resolve(resultsDirectory, "report.json"), JSON.stringify(report, null, 2));
	writeFileSync(resolve(resultsDirectory, "report.md"), renderMarkdown(report));
	log(`report: ${resolve(resultsDirectory, "report.md")}`);
	if (scenarioReports.some((scenario) => scenario.failedRuns > 0)) {
		process.exitCode = 1;
	}
}

main().catch((failure: Error) => {
	console.error(failure.message.startsWith("usage:") ? USAGE : failure.message);
	process.exit(1);
});
