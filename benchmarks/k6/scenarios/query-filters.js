import { setupSession } from "../lib/auth.js";
import { FILTERED } from "../lib/queries.js";
import { queryOptions, queryRunner } from "../lib/query-scenario.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";

export const options = { ...queryOptions(FILTERED), summaryTrendStats: SUMMARY_TREND_STATS };
export const setup = setupSession;
export const run = queryRunner(FILTERED);
export const handleSummary = writeSummary;
export default run;
