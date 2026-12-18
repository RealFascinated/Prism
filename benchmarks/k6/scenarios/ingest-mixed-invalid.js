import { param, project } from "../lib/config.js";
import { sendBatch } from "../lib/ingest.js";
import { ladderScenario, stepTagSets } from "../lib/ladder.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";
import { HTTP_METRICS, INGEST_METRICS, track } from "../lib/thresholds.js";

/** Batches where about 5% of events are invalid: measures what the validation and rejection path costs. */
const BATCH_SIZE = param("BENCH_BATCH_SIZE", 100);
const INVALID_RATIO = param("BENCH_INVALID_RATIO", 0.05);

export const options = {
	scenarios: { invalid: ladderScenario("send", BATCH_SIZE) },
	thresholds: track([...HTTP_METRICS, ...INGEST_METRICS], stepTagSets("invalid")),
	summaryTrendStats: SUMMARY_TREND_STATS,
};

export function send() {
	sendBatch({ batchSize: BATCH_SIZE, apiKey: project().secretKey, invalidRatio: INVALID_RATIO });
}

export const handleSummary = writeSummary;
export default send;
