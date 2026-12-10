import { setupSession } from "../lib/auth.js";
import { TIMESERIES } from "../lib/queries.js";
import { queryOptions, queryRunner } from "../lib/query-scenario.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";

export const options = { ...queryOptions(TIMESERIES), summaryTrendStats: SUMMARY_TREND_STATS };
export const setup = setupSession;
export const run = queryRunner(TIMESERIES);
export const handleSummary = writeSummary;
export default run;
