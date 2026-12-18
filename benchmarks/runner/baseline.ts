import { existsSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { extractEventCounts, extractRows, type K6Summary } from "./aggregate.ts";
import type { ClickhouseStats } from "./clickhouse-stats.ts";
import type { RunManifest } from "./manifest.ts";
import { buildScenarioReport, renderMarkdown, type Report, type RunOutcome, type ScenarioReport } from "./report.ts";
import { SCENARIOS, windowSeconds } from "./scenarios.ts";
import type { ServerStats } from "./server-stats.ts";

function readJson<T>(path: string): T {
	return JSON.parse(readFileSync(path, "utf8")) as T;
}

/** Rebuilds one scenario's report from its `<scenario>/<size>/run-<n>` directories, as written by the runner. */
export function loadScenarioReport(scenario: string, size: string, sizeDirectory: string): { report: ScenarioReport; manifest: RunManifest } {
	const definition = SCENARIOS.find((candidate) => candidate.name === scenario);
	if (!definition) {
		throw new Error(`unknown scenario "${scenario}" in ${sizeDirectory}`);
	}
	const runDirectories = readdirSync(sizeDirectory)
		.filter((name) => name.startsWith("run-"))
		.sort((left, right) => Number(left.slice(4)) - Number(right.slice(4)))
		.map((name) => resolve(sizeDirectory, name));
	let lastManifest: RunManifest | undefined;
	const outcomes: RunOutcome[] = runDirectories.map((directory, index) => {
		const manifest = readJson<RunManifest>(resolve(directory, "manifest.json"));
		const summaryFile = resolve(directory, "summary.json");
		const summaryExists = existsSync(summaryFile);
		const failureReason =
			manifest.failureReason ?? (manifest.k6ExitCode === 0 ? undefined : `k6 exit ${manifest.k6ExitCode}`);
		const ok = manifest.k6ExitCode === 0 && failureReason === undefined && summaryExists;
		lastManifest = manifest;
		const summary = summaryExists ? readJson<K6Summary>(summaryFile) : undefined;
		const clickhouseFile = resolve(directory, "clickhouse-stats.json");
		return {
			ok,
			run: manifest.run ?? index + 1,
			events: manifest.events ?? (summary ? extractEventCounts(summary) : undefined),
			failureReason,
			stats: readJson<ServerStats>(resolve(directory, "server-stats.json")),
			clickhouse: existsSync(clickhouseFile) ? readJson<ClickhouseStats>(clickhouseFile) : undefined,
			rows: ok && summary ? extractRows(summary, windowSeconds(definition, manifest.parameters)) : [],
		};
	});
	if (!lastManifest) {
		throw new Error(`no runs in ${sizeDirectory}`);
	}
	return { report: buildScenarioReport(scenario, size, outcomes), manifest: lastManifest };
}

/** Merges the scenarios found in several result directories into one report; a later directory replaces an earlier one for the same scenario and size. */
export function loadReport(resultDirectories: string[]): Report {
	const scenarios = new Map<string, ScenarioReport>();
	let lastManifest: RunManifest | undefined;
	for (const resultDirectory of resultDirectories) {
		for (const scenario of readdirSync(resultDirectory, { withFileTypes: true }).filter((entry) => entry.isDirectory())) {
			for (const size of readdirSync(resolve(resultDirectory, scenario.name))) {
				const loaded = loadScenarioReport(scenario.name, size, resolve(resultDirectory, scenario.name, size));
				scenarios.set(`${scenario.name}/${size}`, loaded.report);
				lastManifest = loaded.manifest;
			}
		}
	}
	if (!lastManifest) {
		throw new Error("no scenario results found");
	}
	const order = SCENARIOS.map((definition) => definition.name);
	return {
		generatedAt: new Date().toISOString(),
		gitSha: lastManifest.gitSha,
		machine: lastManifest.machine,
		jvmFlags: lastManifest.jvmFlags,
		scenarios: [...scenarios.values()].sort(
			(left, right) => order.indexOf(left.scenario) - order.indexOf(right.scenario) || left.size.localeCompare(right.size),
		),
	};
}

if (import.meta.main) {
	const [outputDirectory, ...resultDirectories] = process.argv.slice(2).filter((argument) => argument !== "--");
	if (!outputDirectory || resultDirectories.length === 0) {
		throw new Error("usage: bun run baseline -- <output directory> <result directory>...");
	}
	const report = loadReport(resultDirectories.map((directory) => resolve(directory)));
	writeFileSync(resolve(outputDirectory, "baseline.json"), JSON.stringify(report, null, 2));
	writeFileSync(resolve(outputDirectory, "baseline-tables.md"), renderMarkdown(report));
	console.log(`${report.scenarios.length} scenarios merged`);
}
