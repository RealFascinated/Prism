import { describe, expect, test } from "bun:test";
import { aggregateClickhouse, type ClickhouseStats } from "./clickhouse-stats.ts";

function runStats(overrides: Partial<ClickhouseStats>): ClickhouseStats {
	return {
		queries: {},
		asyncInserts: { flushes: 0, insertedRows: 0, averageLagMs: 0 },
		parts: { created: 0, merges: 0, mergedRows: 0, mergedBytes: 0 },
		tables: {},
		errors: [],
		...overrides,
	};
}

describe("aggregateClickhouse", () => {
	test("takes the median per figure over the runs that produced it and skips runs with errors", () => {
		const selectOf = (queries: number): ClickhouseStats["queries"] => ({
			Select: {
				queries,
				failed: 0,
				durationP50Ms: 1,
				durationP95Ms: 2,
				durationSumMs: 3,
				readRows: 4,
				readBytes: 5,
				resultRows: 6,
				memoryPeakBytes: 7,
				cpuSeconds: 8,
				osReadBytes: 9,
			},
		});
		const aggregated = aggregateClickhouse([
			runStats({ queries: selectOf(10) }),
			runStats({ queries: { ...selectOf(30), Insert: selectOf(2).Select } }),
			runStats({ queries: selectOf(1000), errors: ["clickhouse stats: timeout"] }),
		]);

		expect(aggregated["queries.Select.queries"]).toEqual({ median: 20, min: 10, max: 30 });
		expect(aggregated["queries.Insert.queries"]).toEqual({ median: 2, min: 2, max: 2 });
	});
});
