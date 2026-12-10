import { param, project } from "./config.js";
import { sendJson } from "./http.js";
import { HTTP_METRICS, track } from "./thresholds.js";
import { RANGES, timeWindow } from "./queries.js";

/**
 * Builds the options and the iteration function for a query scenario: every shape crossed with every range, run at
 * fixed concurrency 1, 8 and 32 one after the other. Requests carry the `query` tag `<shape>.<range>`, so each
 * combination gets its own latency numbers per concurrency level.
 */

const CONCURRENCY_LEVELS = [1, 8, 32];

function levels() {
	const raw = param("BENCH_CONCURRENCY", CONCURRENCY_LEVELS.join(","), "1,4");
	return String(raw).split(",").map(Number);
}

function rangeNames() {
	const raw = param("BENCH_RANGES", Object.keys(RANGES).join(","), "1h,24h");
	return String(raw).split(",");
}

export function queryOptions(shapes) {
	const durationSeconds = param("BENCH_DURATION", 60, 4);
	const scenarios = {};
	const tagSets = [];
	let offsetSeconds = 0;
	for (const concurrency of levels()) {
		const name = `c${concurrency}`;
		scenarios[name] = {
			executor: "constant-vus",
			exec: "run",
			vus: concurrency,
			duration: `${durationSeconds}s`,
			startTime: `${offsetSeconds}s`,
			gracefulStop: "10s",
		};
		offsetSeconds += durationSeconds + 5;
		for (const shapeName of Object.keys(shapes)) {
			for (const rangeName of rangeNames()) {
				tagSets.push({ scenario: name, query: `${shapeName}.${rangeName}` });
			}
		}
	}
	return { scenarios, thresholds: track([...HTTP_METRICS], tagSets) };
}

/** Returns the `run` function: each iteration walks the shape and range combinations in order. */
export function queryRunner(shapes) {
	const combinations = [];
	for (const shapeName of Object.keys(shapes)) {
		for (const rangeName of rangeNames()) {
			combinations.push({ shapeName, rangeName });
		}
	}
	return (session) => {
		const { shapeName, rangeName } = combinations[(__ITER + __VU) % combinations.length];
		sendJson(
			"POST",
			`/api/v1/projects/${project().id}/query`,
			shapes[shapeName](timeWindow(rangeName)),
			session,
			{ tags: { query: `${shapeName}.${rangeName}` } },
		);
	};
}
