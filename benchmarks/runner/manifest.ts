import { createClient } from "@clickhouse/client";
import { existsSync, readFileSync } from "node:fs";
import { cpus, release, totalmem } from "node:os";
import { API_URL, BACKEND_PID_FILE, CLICKHOUSE, REPOSITORY_ROOT, type RunParameters } from "./config.ts";
import { COUNT_PROJECT_EVENTS } from "../seed/sql.ts";
import type { SeedFile } from "../seed/seed-file.ts";
import type { RunEventCounts } from "./aggregate.ts";

export interface RunManifest {
	startedAt: string;
	finishedAt?: string;
	gitSha: string;
	gitDirty: boolean;
	/** Name of the build under test, from `--label`. */
	label?: string;
	scenario: string;
	run: number;
	parameters: RunParameters;
	profiled: boolean;
	apiUrl: string;
	jvmFlags: string[];
	projectEvents: number;
	machine: { cpuModel: string; logicalCores: number; memoryGigabytes: number; kernel: string; bun: string; k6: string };
	k6ExitCode?: number;
	/** Accepted, rejected and failed event counts of an ingest run. */
	events?: RunEventCounts;
	/** Why the runner marked this run failed, e.g. unexpected rejected events. */
	failureReason?: string;
}

async function git(...args: string[]): Promise<string> {
	const process = Bun.spawn(["git", ...args], { cwd: REPOSITORY_ROOT, stdout: "pipe", stderr: "ignore" });
	return (await new Response(process.stdout).text()).trim();
}

/** JVM arguments of the running backend, taken from its command line (everything before `-jar`). */
export function jvmFlags(): string[] {
	if (!existsSync(BACKEND_PID_FILE)) {
		return [];
	}
	const pid = readFileSync(BACKEND_PID_FILE, "utf8").trim();
	const arguments_ = readFileSync(`/proc/${pid}/cmdline`, "utf8").split("\0").filter(Boolean);
	return arguments_.slice(1, arguments_.indexOf("-jar"));
}

async function projectEvents(projectId: string): Promise<number> {
	const client = createClient({
		url: CLICKHOUSE.url,
		username: CLICKHOUSE.username,
		password: CLICKHOUSE.password,
		database: CLICKHOUSE.database,
	});
	try {
		const result = await client.query({ query: COUNT_PROJECT_EVENTS, query_params: { projectId }, format: "JSONEachRow" });
		const [row] = await result.json<{ total: string }>();
		return Number(row.total);
	} finally {
		await client.close();
	}
}

async function k6Version(k6Binary: string): Promise<string> {
	const process = Bun.spawn([k6Binary, "version"], { stdout: "pipe", stderr: "ignore" });
	return (await new Response(process.stdout).text()).trim();
}

/** Everything needed to interpret and reproduce a run, captured before it starts. */
export async function buildManifest(
	scenario: string,
	run: number,
	parameters: RunParameters,
	profiled: boolean,
	seed: SeedFile,
	k6Binary: string,
	label?: string,
): Promise<RunManifest> {
	const [gitSha, status, events, k6] = await Promise.all([
		git("rev-parse", "HEAD"),
		git("status", "--porcelain", "--", "backend"),
		projectEvents(seed.projects[parameters.size].id),
		k6Version(k6Binary),
	]);
	return {
		startedAt: new Date().toISOString(),
		gitSha,
		gitDirty: status.length > 0,
		label,
		scenario,
		run,
		parameters,
		profiled,
		apiUrl: API_URL,
		jvmFlags: jvmFlags(),
		projectEvents: events,
		machine: {
			cpuModel: cpus()[0]?.model ?? "unknown",
			logicalCores: cpus().length,
			memoryGigabytes: Math.round(totalmem() / 2 ** 30),
			kernel: release(),
			bun: Bun.version,
			k6,
		},
	};
}
