import exec from "k6/execution";
import { param } from "./config.js";

/**
 * A stepped ramp for finding saturation: one `ramping-arrival-rate` scenario whose rate climbs through the target
 * events-per-second ladder. Each step is held long enough to measure and is tagged with its target (`eps<rate>`), so
 * every step gets its own latency and error numbers.
 *
 * The scenario's request rate for a step is the step's events per second divided by the batch size.
 */

/** Default target ladder in events per second; override with BENCH_LADDER as a comma-separated list. */
const DEFAULT_LADDER = [2000, 5000, 10000, 20000, 40000, 80000, 160000];
const SMOKE_LADDER = [500, 1000];

export function ladderSteps() {
	const raw = param("BENCH_LADDER", DEFAULT_LADDER.join(","), SMOKE_LADDER.join(","));
	return String(raw).split(",").map(Number);
}

/** Seconds a step ramps to its rate before it is held. */
export function rampSeconds() {
	return param("BENCH_RAMP_SECONDS", 1);
}

export function stepSeconds() {
	return param("BENCH_STEP_SECONDS", 30, 4);
}

/** The step tag for a target events-per-second value. */
export function stepTag(eventsPerSecond) {
	return `eps${eventsPerSecond}`;
}

/** Requests per second needed to reach `eventsPerSecond` with batches of `batchSize`. */
export function requestRate(eventsPerSecond, batchSize) {
	return Math.max(1, Math.round(eventsPerSecond / batchSize));
}

/** The k6 scenario definition for one batch size. `execName` is the exported function that sends a request. */
export function ladderScenario(execName, batchSize) {
	const holdSeconds = stepSeconds();
	const stages = [];
	for (const eventsPerSecond of ladderSteps()) {
		const target = requestRate(eventsPerSecond, batchSize);
		stages.push({ target, duration: `${rampSeconds()}s` });
		stages.push({ target, duration: `${holdSeconds}s` });
	}
	return {
		executor: "ramping-arrival-rate",
		exec: execName,
		startRate: requestRate(ladderSteps()[0], batchSize),
		timeUnit: "1s",
		preAllocatedVUs: param("BENCH_PRE_VUS", 200, 20),
		maxVUs: param("BENCH_MAX_VUS", 2000, 100),
		stages,
	};
}

/** Total seconds one ladder takes, used to offset sequential scenarios. */
export function ladderSeconds() {
	return ladderSteps().length * (stepSeconds() + rampSeconds());
}

/** The tag of the step the running scenario is currently in. */
export function currentStep() {
	const stepLength = stepSeconds() + rampSeconds();
	const elapsedSeconds = (Date.now() - exec.scenario.startTime) / 1000;
	const steps = ladderSteps();
	const index = Math.min(steps.length - 1, Math.max(0, Math.floor(elapsedSeconds / stepLength)));
	return stepTag(steps[index]);
}

/** Tag sets (`scenario` plus `step`) for the thresholds that expose each step's sub-metrics. */
export function stepTagSets(scenarioName) {
	return ladderSteps().map((eventsPerSecond) => ({ scenario: scenarioName, step: stepTag(eventsPerSecond) }));
}
