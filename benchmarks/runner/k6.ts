import { K6_BINARY, K6_SCRIPTS, SEED_FILE, API_URL, type RunParameters } from "./config.ts";

/** The `BENCH_*` variables the k6 scripts read, derived from the run parameters. */
export function k6Environment(parameters: RunParameters, summaryFile: string): Record<string, string> {
	const environment: Record<string, string> = {
		BENCH_SEED_FILE: SEED_FILE,
		BENCH_API_URL: API_URL,
		BENCH_SUMMARY_FILE: summaryFile,
		BENCH_SIZE: parameters.size,
		BENCH_SMOKE: parameters.smoke ? "1" : "0",
		BENCH_DURATION: String(parameters.durationSeconds),
		BENCH_STEP_SECONDS: String(parameters.stepSeconds),
		BENCH_RAMP_SECONDS: String(parameters.rampSeconds),
		K6_NO_USAGE_REPORT: "true",
		...parameters.extra,
	};
	if (parameters.vus !== undefined) {
		environment.BENCH_VUS = String(parameters.vus);
	}
	if (parameters.rate !== undefined) {
		environment.BENCH_RATE = String(parameters.rate);
	}
	return environment;
}

/** Runs one k6 script to completion, writing its console output to `logFile`; returns k6's exit code. */
export async function runK6(script: string, parameters: RunParameters, summaryFile: string, logFile: string): Promise<number> {
	const process = Bun.spawn([K6_BINARY, "run", "--quiet", "--no-color", `${K6_SCRIPTS}/${script}`], {
		env: { ...Bun.env, ...k6Environment(parameters, summaryFile) },
		stdout: Bun.file(logFile),
		stderr: Bun.file(logFile),
	});
	return process.exited;
}
