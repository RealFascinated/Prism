/**
 * Writes the full end-of-test data to the file named by `BENCH_SUMMARY_FILE`. The runner turns it into reports; k6's
 * own console summary is suppressed.
 */
export function writeSummary(data) {
	return { [__ENV.BENCH_SUMMARY_FILE]: JSON.stringify(data) };
}

export const SUMMARY_TREND_STATS = ["avg", "min", "med", "max", "p(90)", "p(95)", "p(99)"];
