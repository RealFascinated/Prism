import type { ProjectSize } from "../seed/config.ts";
import type { RunParameters } from "./config.ts";

export type ScenarioKind = "ladder" | "windowed";

export interface ScenarioDefinition {
	name: string;
	script: string;
	kind: ScenarioKind;
	description: string;
	/** Project size a scenario always runs against; only the query scenarios are measured across every `--size`. */
	fixedSize?: ProjectSize;
	/** Seconds of one measured window by default, and in smoke mode. */
	durationSeconds: { normal: number; smoke: number; quick: number };
}

/** Ladder scenarios hold each step for these many seconds. */
export const STEP_SECONDS = { normal: 30, smoke: 4, quick: 10 };
/** Seconds each ladder step ramps before it is held; matches the default of `BENCH_RAMP_SECONDS` in `k6/lib/ladder.js`. */
export const RAMP_SECONDS = { normal: 1, smoke: 1, quick: 2 };

/**
 * The `--quick` profile: one run per scenario, a 5 s cooldown, the large project only, short windows, a four-step
 * ingest ladder over batch sizes 10, 100 and 500, query concurrency 8 and 32 and a 60 s mixed run. It trades precision
 * for a suite that takes about ten minutes, so use it to compare two builds on the same machine, not for absolute capacity.
 */
export const QUICK = {
	runs: 1,
	cooldownSeconds: 5,
	size: "large" as ProjectSize,
	extra: {
		BENCH_LADDER: "10000,20000,40000,80000",
		BENCH_BATCH_SIZES: "10,100,500",
		BENCH_GAP_SECONDS: "3",
		BENCH_CONCURRENCY: "8,32",
	},
};

const WINDOWED = (
	name: string,
	description: string,
	normal: number,
	smoke: number,
	quick: number,
	fixedSize?: ProjectSize,
): ScenarioDefinition => ({
	name,
	fixedSize,
	script: `${name}.js`,
	kind: "windowed",
	description,
	durationSeconds: { normal, smoke, quick },
});

const LADDER = (name: string, description: string): ScenarioDefinition => ({
	name,
	fixedSize: "large",
	script: `${name}.js`,
	kind: "ladder",
	description,
	durationSeconds: { normal: 0, smoke: 0, quick: 0 },
});

export const SCENARIOS: ScenarioDefinition[] = [
	LADDER("ingest-batch", "SECRET key, batch sizes 1/10/100/500, stepped arrival rate to find saturation"),
	LADDER("ingest-public", "PUBLIC key with Origin header, stepped arrival rate"),
	LADDER("ingest-mixed-invalid", "5% invalid events, stepped arrival rate"),
	WINDOWED("query-timeseries", "count time series, auto/1h/1d intervals, at concurrency 1/8/32", 60, 4, 10),
	WINDOWED("query-group-by", "group by event name and properties", 60, 4, 10),
	WINDOWED("query-aggregations", "unique actors, percentiles, averages, first/last seen", 60, 4, 10),
	WINDOWED("query-table", "stat totals, top-N tables, first/last seen tables", 60, 4, 10),
	WINDOWED("query-filters", "JSON property filters", 60, 4, 10),
	WINDOWED("metadata", "properties, property values, event names, overview dashboard, admin metrics", 60, 10, 10, "medium"),
	WINDOWED("dashboards-crud", "dashboard create/read/update/revisions/restore/delete cycles", 60, 10, 10, "medium"),
	WINDOWED("orgs-crud", "org, project, API key and invite cycles", 60, 10, 10, "medium"),
	WINDOWED("auth", "login (Argon2), /auth/me lookups, login+logout cycles", 30, 5, 10, "medium"),
	WINDOWED("mixed", "80% ingest, 15% dashboard queries, 5% light reads", 600, 10, 60, "medium"),
];

export const SUITES: Record<string, string[]> = {
	ingest: ["ingest-batch", "ingest-public", "ingest-mixed-invalid"],
	/** Everything the standard quick check leaves out unless `--all-groups` is given. */
	others: ["metadata", "dashboards-crud", "orgs-crud", "auth", "mixed"],
	query: ["query-timeseries", "query-group-by", "query-aggregations", "query-table", "query-filters"],
	crud: ["dashboards-crud", "orgs-crud"],
	all: SCENARIOS.map((scenario) => scenario.name),
	quick: [
		"ingest-batch",
		"query-timeseries",
		"query-group-by",
		"query-aggregations",
		"query-table",
		"query-filters",
		"metadata",
		"dashboards-crud",
		"orgs-crud",
		"auth",
		"mixed",
	],
};

/** Whether a scenario sends ingest batches whose events must be accounted and checked for rejections. */
export function ingestsEvents(definition: ScenarioDefinition): boolean {
	return definition.name.startsWith("ingest-") || definition.name === "mixed";
}

/** Looks a scenario or suite name up; throws with the valid names when it is neither. */
export function resolveTargets(name: string): ScenarioDefinition[] {
	const names = SUITES[name] ?? [name];
	return names.map((scenarioName) => {
		const definition = SCENARIOS.find((scenario) => scenario.name === scenarioName);
		if (!definition) {
			const valid = [...SCENARIOS.map((scenario) => scenario.name), ...Object.keys(SUITES)].join(", ");
			throw new Error(`unknown scenario or suite "${name}"; valid names: ${valid}`);
		}
		return definition;
	});
}

/** Seconds of traffic behind every row of a scenario's summary, which turns request counts into rates. */
export function windowSeconds(definition: ScenarioDefinition, parameters: RunParameters): number {
	return definition.kind === "ladder" ? parameters.stepSeconds + parameters.rampSeconds : parameters.durationSeconds;
}

/** The sizes a scenario runs against: its fixed size, or every requested size for the query scenarios. */
export function sizesFor(definition: ScenarioDefinition, requested: ProjectSize[]): ProjectSize[] {
	return definition.fixedSize ? [definition.fixedSize] : requested;
}
