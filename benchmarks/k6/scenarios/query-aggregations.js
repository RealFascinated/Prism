import { setupSession } from "../lib/auth.js";
import { AGGREGATIONS } from "../lib/queries.js";
import { queryOptions, queryRunner } from "../lib/query-scenario.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";

export const options = { ...queryOptions(AGGREGATIONS), summaryTrendStats: SUMMARY_TREND_STATS };
export const setup = setupSession;
export const run = queryRunner(AGGREGATIONS);
export const handleSummary = writeSummary;
export default run;
