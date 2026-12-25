import { parseArgs } from "node:util";
import { PROJECT_SIZES, type ProjectSize } from "../seed/config.ts";
import type { RunParameters } from "./config.ts";
import { QUICK, RAMP_SECONDS, STEP_SECONDS, type ScenarioDefinition } from "./scenarios.ts";

export interface BenchArguments {
	target: string;
	runs: number;
	cooldownSeconds: number;
	sizes: ProjectSize[];
	profile: boolean;
	smoke: boolean;
	quick: boolean;
	label?: string;
	vus?: number;
	rate?: number;
	durationSeconds?: number;
	stepSeconds?: number;
	extra: Record<string, string>;
}

export const USAGE = `usage: bun run bench -- <scenario|suite> [options]
  --runs <n>          executions per scenario and size (default 3, 1 with --smoke)
  --cooldown <s>      pause between runs (default 30, 2 with --smoke)
  --size <name>       small | medium | large | all (default small); only the query scenarios use it,
                      the others always run on their fixed size (ingest large, the rest medium)
  --vus <n>           virtual users / concurrency, where the scenario takes one
  --rate <n>          request rate, where the scenario takes one
  --duration <s>      seconds per measured window
  --step-seconds <s>  seconds per ladder step in ingest scenarios
  --set NAME=VALUE    extra BENCH_* variable for the k6 script (repeatable), e.g. --set BENCH_BATCH_SIZES=10,100
  --smoke             tiny parameters, a few seconds per scenario
  --quick             comparison profile (about 10 minutes for the "quick" suite): 1 run, 5 s cooldown, large project,
                      10 s windows, 4-step ingest ladder at batch sizes 10/100/500, query concurrency 8 and 32
  --label <name>      name stored in each run manifest, e.g. the build being measured
  --profile           record a JFR profile of the backend during each run`;

function numberOption(value: string | undefined, name: string): number | undefined {
	if (value === undefined) {
		return undefined;
	}
	const parsed = Number(value);
	if (!Number.isFinite(parsed) || parsed <= 0) {
		throw new Error(`--${name} must be a positive number`);
	}
	return parsed;
}

export function parseArguments(argv: string[]): BenchArguments {
	const { values, positionals } = parseArgs({
		args: argv.filter((argument) => argument !== "--"),
		allowPositionals: true,
		options: {
			runs: { type: "string" },
			cooldown: { type: "string" },
			size: { type: "string", default: "small" },
			vus: { type: "string" },
			rate: { type: "string" },
			duration: { type: "string" },
			"step-seconds": { type: "string" },
			set: { type: "string", multiple: true },
			smoke: { type: "boolean", default: false },
			quick: { type: "boolean", default: false },
			label: { type: "string" },
			profile: { type: "boolean", default: false },
		},
	});
	if (positionals.length !== 1) {
		throw new Error(USAGE);
	}
	if (values.size !== "all" && !PROJECT_SIZES.includes(values.size as ProjectSize)) {
		throw new Error(`--size must be ${PROJECT_SIZES.join(", ")} or all`);
	}
	if (values.quick && values.smoke) {
		throw new Error("--quick and --smoke cannot be combined");
	}
	const extra: Record<string, string> = values.quick ? { ...QUICK.extra } : {};
	for (const assignment of values.set ?? []) {
		const separator = assignment.indexOf("=");
		if (separator < 1 || !assignment.startsWith("BENCH_")) {
			throw new Error(`--set expects BENCH_NAME=VALUE, got "${assignment}"`);
		}
		extra[assignment.slice(0, separator)] = assignment.slice(separator + 1);
	}
	const smoke = values.smoke;
	const quick = values.quick;
	const runs = numberOption(values.runs, "runs") ?? (quick ? QUICK.runs : smoke ? 1 : 3);
	if (!Number.isInteger(runs)) {
		throw new Error("--runs must be a whole number");
	}
	return {
		target: positionals[0],
		runs,
		cooldownSeconds: numberOption(values.cooldown, "cooldown") ?? (quick ? QUICK.cooldownSeconds : smoke ? 2 : 30),
		sizes: quick ? [QUICK.size] : values.size === "all" ? PROJECT_SIZES : [values.size as ProjectSize],
		quick,
		label: values.label,
		profile: values.profile,
		smoke,
		vus: numberOption(values.vus, "vus"),
		rate: numberOption(values.rate, "rate"),
		durationSeconds: numberOption(values.duration, "duration"),
		stepSeconds: numberOption(values["step-seconds"], "step-seconds"),
		extra,
	};
}

/** Fills in the scenario's default window lengths for the flags the user did not give. */
export function parametersFor(definition: ScenarioDefinition, size: ProjectSize, given: BenchArguments): RunParameters {
	const mode = given.quick ? "quick" : given.smoke ? "smoke" : "normal";
	return {
		size,
		smoke: given.smoke,
		durationSeconds: given.durationSeconds ?? definition.durationSeconds[mode],
		stepSeconds: given.stepSeconds ?? STEP_SECONDS[mode],
		rampSeconds: RAMP_SECONDS[mode],
		vus: given.vus,
		rate: given.rate,
		extra: given.extra,
	};
}
