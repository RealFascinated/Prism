import { describe, expect, test } from "bun:test";
import {
	aggregateRuns,
	extractEventCounts,
	extractRows,
	findSaturation,
	ingestFailureReason,
	spread,
	type K6Summary,
	type Row,
} from "./aggregate.ts";

function metric(values: Record<string, number>) {
	return { type: "trend", values };
}

function summaryFor(selector: string, requests: number, p99: number, failed: number): K6Summary {
	return {
		metrics: {
			[`http_reqs{${selector}}`]: metric({ count: requests, rate: 0 }),
			[`http_req_duration{${selector}}`]: metric({ med: 5, "p(95)": 9, "p(99)": p99 }),
			[`http_req_failed{${selector}}`]: metric({ rate: failed }),
			http_reqs: metric({ count: 999999 }),
		},
	};
}

function ladderRow(step: string, requestsPerSecond: number, p99: number, errorRate: number): Row {
	return {
		scenario: "b100",
		tags: { step },
		requests: 0,
		requestsPerSecond,
		acceptedEventsPerSecond: requestsPerSecond * 100,
		rejectedEventsPerSecond: 0,
		failedEventsPerSecond: 0,
		p50: 1,
		p95: 2,
		p99,
		errorRate,
	};
}

describe("spread", () => {
	test("odd count takes the middle value", () => {
		expect(spread([9, 1, 5])).toEqual({ median: 5, min: 1, max: 9 });
	});

	test("even count averages the middle two", () => {
		expect(spread([4, 1, 2, 3]).median).toBe(2.5);
	});
});

describe("extractRows", () => {
	test("reads tags in any order and divides by the window", () => {
		const rows = extractRows(summaryFor("step:eps500,scenario:b100", 300, 12, 0.01), 10);
		expect(rows).toHaveLength(1);
		expect(rows[0]).toMatchObject({ scenario: "b100", tags: { step: "eps500" }, requestsPerSecond: 30, p99: 12, errorRate: 0.01 });
	});

	test("ignores untagged and zero-request metrics", () => {
		expect(extractRows(summaryFor("scenario:c1,query:x", 0, 1, 0), 10)).toHaveLength(0);
		expect(extractRows(summaryFor("expected_response:true", 10, 1, 0), 10)).toHaveLength(0);
	});

	test("throws instead of reporting 0 when a row lacks http_req_failed", () => {
		const summary = summaryFor("scenario:b100,step:eps500", 300, 12, 0);
		delete summary.metrics["http_req_failed{scenario:b100,step:eps500}"];
		expect(() => extractRows(summary, 10)).toThrow("has no http_req_failed metric");
	});
});

describe("extractEventCounts", () => {
	test("reads untagged counters per run and treats only unexpected rejections as a failure", () => {
		const summary: K6Summary = {
			metrics: {
				events_accepted: metric({ count: 990 }),
				events_rejected: metric({ count: 10 }),
				events_rejected_actor_context: metric({ count: 2 }),
				events_rejected_unexpected: metric({ count: 2 }),
				events_failed: metric({ count: 5 }),
			},
		};
		const counts = extractEventCounts(summary);
		expect(counts).toEqual({ accepted: 990, rejected: 10, rejectedActorContext: 2, rejectedUnexpected: 2, failed: 5 });
		expect(ingestFailureReason(counts, true)).toContain("rejected 2 event(s)");
		expect(ingestFailureReason({ ...counts!, rejectedUnexpected: 0, rejectedActorContext: 0 }, true)).toBeUndefined();
		expect(ingestFailureReason(undefined, true)).toContain("no event counters");
	});
});

describe("extractRows ingest counters", () => {
	test("reports accepted, rejected and failed events per second separately", () => {
		const summary = summaryFor("scenario:b100,step:eps500", 10, 12, 0);
		for (const [name, count] of [["events_accepted", 900], ["events_rejected", 80], ["events_failed", 20]] as const) {
			summary.metrics[`${name}{scenario:b100,step:eps500}`] = { type: "counter", values: { count } };
		}
		const [row] = extractRows(summary, 10);
		expect(row.acceptedEventsPerSecond).toBe(90);
		expect(row.rejectedEventsPerSecond).toBe(8);
		expect(row.failedEventsPerSecond).toBe(2);
	});
});

describe("aggregateRuns", () => {
	test("takes the median across runs per row", () => {
		const runs = [
			[ladderRow("eps1000", 10, 100, 0)],
			[ladderRow("eps1000", 30, 300, 0)],
			[ladderRow("eps1000", 20, 200, 0)],
		];
		const [row] = aggregateRuns(runs);
		expect(row.runs).toBe(3);
		expect(row.requestsPerSecond).toEqual({ median: 20, min: 10, max: 30 });
		expect(row.p99.median).toBe(200);
	});
});

describe("findSaturation", () => {
	const ladder = (rows: Row[]) => findSaturation(aggregateRuns([rows]));

	test("reports the highest step that held its limits", () => {
		const [result] = ladder([
			ladderRow("eps1000", 10, 20, 0),
			ladderRow("eps2000", 20, 80, 0),
			ladderRow("eps4000", 40, 900, 0),
		]);
		expect(result.sustained?.step).toBe("eps2000");
		expect(result.firstFailingStep).toBe("eps4000");
	});

	test("a step that recovers after a failure does not count", () => {
		const [result] = ladder([
			ladderRow("eps1000", 10, 20, 0),
			ladderRow("eps2000", 20, 800, 0),
			ladderRow("eps4000", 40, 50, 0),
		]);
		expect(result.sustained?.step).toBe("eps1000");
	});

	test("errors over 0.1% or an unreached target fail a step", () => {
		const [result] = ladder([ladderRow("eps1000", 10, 20, 0.002)]);
		expect(result.sustained).toBeUndefined();
		const [slow] = ladder([ladderRow("eps1000", 5, 20, 0)]);
		expect(slow.firstFailingStep).toBe("eps1000");
	});
});
