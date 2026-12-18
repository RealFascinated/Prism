import { param, project } from "../lib/config.js";
import { sendBatch } from "../lib/ingest.js";
import { ladderScenario, ladderSeconds, stepTagSets } from "../lib/ladder.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";
import { HTTP_METRICS, INGEST_METRICS, track } from "../lib/thresholds.js";

/**
 * Sweeps batch sizes with the SECRET key. 1000 is left out of the default ladder: it is over the 500-event limit and
 * only measures the refusal path, so run it on its own with `--set BENCH_BATCH_SIZES=1000`.
 */
const BATCH_SIZES = String(param("BENCH_BATCH_SIZES", "1,10,100,500", "1,100")).split(",").map(Number);
const GAP_SECONDS = param("BENCH_GAP_SECONDS", 10, 2);

const scenarios = {};
const tagSets = [];
BATCH_SIZES.forEach((batchSize, index) => {
	const name = `b${batchSize}`;
	scenarios[name] = {
		...ladderScenario(`send${batchSize}`, batchSize),
		startTime: `${index * (ladderSeconds() + GAP_SECONDS)}s`,
		gracefulStop: "10s",
	};
	tagSets.push(...stepTagSets(name));
});

export const options = {
	scenarios,
	thresholds: track([...HTTP_METRICS, ...INGEST_METRICS], tagSets),
	summaryTrendStats: SUMMARY_TREND_STATS,
};

function send(batchSize) {
	sendBatch({ batchSize, apiKey: project().secretKey });
}

export function send1() { send(1); }
export function send10() { send(10); }
export function send100() { send(100); }
export function send500() { send(500); }
export function send1000() { send(1000); }

export const handleSummary = writeSummary;
export default send100;
