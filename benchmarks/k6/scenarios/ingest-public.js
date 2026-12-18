import { param, project } from "../lib/config.js";
import { sendBatch } from "../lib/ingest.js";
import { ladderScenario, stepTagSets } from "../lib/ladder.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";
import { HTTP_METRICS, INGEST_METRICS, track } from "../lib/thresholds.js";

/** The PUBLIC key path: browser-style requests with an Origin header that the key allows. */
const BATCH_SIZE = param("BENCH_BATCH_SIZE", 10);

export const options = {
	scenarios: { public: ladderScenario("send", BATCH_SIZE) },
	thresholds: track([...HTTP_METRICS, ...INGEST_METRICS], stepTagSets("public")),
	summaryTrendStats: SUMMARY_TREND_STATS,
};

export function send() {
	const seeded = project();
	sendBatch({ batchSize: BATCH_SIZE, apiKey: seeded.publicKey, origin: seeded.publicKeyOrigin });
}

export const handleSummary = writeSummary;
export default send;
