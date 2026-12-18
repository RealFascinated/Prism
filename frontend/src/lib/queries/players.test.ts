import { describe, expect, test } from "bun:test"
import type { GameAnalyticsResponse } from "./game-analytics"

import {
	type ActorDistribution,
	activityMatrix,
	bucketRanges,
	clientShareRows,
	clientTemplate,
	cohortTemplate,
	dailyTemplate,
	type DistributionState,
	distributionMeasure,
	distributionStateOf,
	distributionTemplate,
	entrantGroups,
	groupLabelOf,
	isPlayerKindEnabled,
	numberOrNull,
	pingFigureOf,
	pingRowsOf,
	pingSampleFloor,
	pingStateOf,
	playerMetric,
	protocolLabelOf,
	retentionFigure,
	seriesValues,
	sessionTemplate,
	tableFigures,
	withInstants,
} from "./players"

const absoluteRange = {
	from: "2026-01-01T00:00:00.000Z",
	to: "2026-01-08T00:00:00.000Z",
}

const serverId = "019b1d12-7947-7aff-8112-3ae88fabc922"

/** An answer with the given coverage status and nothing else. */
function answerWith(
	status: "building" | "partial" | "ready",
	extra: Partial<GameAnalyticsResponse> = {}
): GameAnalyticsResponse {
	return {
		from: "2026-01-01T00:00:00.000Z",
		to: "2026-01-08T00:00:00.000Z",
		elapsed_ms: 1,
		coverage: { revision: 1, status, gaps: [] },
		...extra,
	}
}

describe("time scope", () => {
	test("an absolute range is sent as the same instants", () => {
		const request = withInstants(
			dailyTemplate([playerMetric.dau], undefined),
			absoluteRange,
			new Date("2026-02-01T00:00:00.000Z")
		)
		expect(request.from).toBe(absoluteRange.from)
		expect(request.to).toBe(absoluteRange.to)
	})

	test("a relative range resolves against the time it is read at", () => {
		const request = withInstants(
			dailyTemplate([playerMetric.dau], undefined),
			{ from: "now-7d", to: "now" },
			new Date("2026-01-08T00:00:00.000Z")
		)
		expect(request.from).toBe("2026-01-01T00:00:00.000Z")
		expect(request.to).toBe("2026-01-08T00:00:00.000Z")
	})
})

describe("server scope", () => {
	test("the network has no scope, and a server scopes every template to its players", () => {
		expect(dailyTemplate([playerMetric.dau], undefined)).not.toHaveProperty(
			"server_scope"
		)
		expect(cohortTemplate(undefined)).not.toHaveProperty("server_scope")

		expect(dailyTemplate([playerMetric.dau], serverId)).toMatchObject({
			server_scope: serverId,
		})
		expect(sessionTemplate([playerMetric.sessions], serverId)).toMatchObject({
			server_scope: serverId,
		})
		expect(cohortTemplate(serverId, "country")).toMatchObject({
			server_scope: serverId,
		})
		expect(dailyTemplate([playerMetric.dau], serverId)).not.toHaveProperty(
			"filters"
		)
	})
})

describe("disabled preset", () => {
	test("a project that does not enable players has no player kind", () => {
		expect(isPlayerKindEnabled([{ kind: "bot" }])).toBe(false)
		expect(isPlayerKindEnabled([])).toBe(false)
	})
})

describe("null ratios and unknown values", () => {
	test("an unknown figure is null, never zero, and a series keeps unknown buckets as null", () => {
		expect(numberOrNull(undefined)).toBeNull()
		expect(numberOrNull(Number.NaN)).toBeNull()
		expect(numberOrNull(0)).toBe(0)

		const response = answerWith("ready", {
			series: [
				{
					metric: playerMetric.dau,
					group: {},
					values: [12, Number.NaN, 7],
				},
			],
		})
		expect(seriesValues(response, playerMetric.dau)).toEqual([12, null, 7])
	})

	test.each<
		[
			string,
			Parameters<typeof retentionFigure>[0],
			ReturnType<typeof retentionFigure>,
		]
	>([
		[
			"an empty cohort has unknown retention, not 0%",
			{ cohortSize: 0, retention: null, immatureCohorts: 0 },
			{ state: "unknown" },
		],
		[
			"an immature cohort is pending, not 0%",
			{ cohortSize: 40, retention: null, immatureCohorts: 2 },
			{ state: "pending" },
		],
		[
			"a mature cohort shows its return rate",
			{ cohortSize: 4, retention: 0.5, immatureCohorts: 0 },
			{ state: "value", value: 0.5 },
		],
	])("%s", (_name, figure, expected) => {
		expect(retentionFigure(figure)).toEqual(expected)
	})
})

describe("acquisition groups", () => {
	const countryAnswer = answerWith("ready", {
		columns: [
			{ key: "country", type: "group" },
			{ key: "acquisition_state", type: "group" },
			{ key: "horizon", type: "group" },
			{ key: "cohort_size", type: "metric" },
			{ key: "retained_actors", type: "metric" },
			{ key: "retention", type: "metric" },
			{ key: "immature_cohorts", type: "metric" },
		],
		rows: [
			["all", "all", 7, 118, 33, 0.28, 0],
			["DE", "value", 7, 106, 32, 0.3, 0],
			["unknown", "unknown", 7, 12, 1, null, 0],
		],
	})

	test("regression: the total row is not a group, unknown is its own row", () => {
		const groups = entrantGroups(countryAnswer, "country")
		expect(groups.map((group) => group.group)).toEqual(["DE", "unknown"])
		expect(groupLabelOf("unknown")).toBe("Unknown")
		expect(groupLabelOf("unattributed")).toBe("Unattributed")
	})

	test("a whole-range table reads each figure as its column names it", () => {
		const figures = tableFigures(
			answerWith("ready", {
				columns: [
					{ key: "sessions", type: "metric" },
					{ key: "avg_session_ms", type: "metric" },
				],
				rows: [[null, 300000]],
			})
		)
		expect(figures.get("sessions")).toBeNull()
		expect(figures.get("avg_session_ms")).toBe(300000)
	})
})

describe("distributions", () => {
	test("a distribution request carries only the scope and the measure", () => {
		const request = withInstants(
			distributionTemplate(distributionMeasure.activityGrid, serverId),
			absoluteRange,
			new Date("2026-02-01T00:00:00.000Z")
		)
		expect(request.distribution).toEqual({ measure: "activity_grid" })
		expect(request.server_scope).toBe(serverId)
		expect(request).not.toHaveProperty("filters")
		expect(request).not.toHaveProperty("metrics")
		expect(request).not.toHaveProperty("interval")
	})

	test("the last bucket is open-ended and every other bucket ends at the next edge", () => {
		expect(bucketRanges([0, 60_000, 600_000])).toEqual([
			{ lower: 0, upper: 60_000 },
			{ lower: 60_000, upper: 600_000 },
			{ lower: 600_000, upper: null },
		])
	})

	test.each<[string, [ActorDistribution, number], DistributionState]>([
		[
			"a building answer has no figures to show yet",
			[{ measure: "early_dropoff", status: "building" }, 10],
			"processing",
		],
		[
			"an answer with no population is empty, not zero",
			[{ measure: "early_dropoff", status: "ok" }, 0],
			"empty",
		],
		[
			"an answer with actors is ready",
			[{ measure: "early_dropoff", status: "ok" }, 42],
			"ready",
		],
	])("%s", (_name, [distribution, population], expected) => {
		expect(distributionStateOf(distribution, population)).toBe(expected)
	})

	test("an activity grid places cells by weekday and hour and reads missing hours as unknown", () => {
		const matrix = activityMatrix([
			{ weekday: 7, hour: 23, observed_hours: 4, average_actors: 3.5 },
			{ weekday: 1, hour: 0, observed_hours: 0 },
		])
		expect(matrix).toHaveLength(7)
		expect(matrix[0]).toHaveLength(24)
		expect(matrix[0][0]).toEqual({
			weekday: 1,
			hour: 0,
			observedHours: 0,
			averageActors: null,
		})
		expect(matrix[6][23]).toEqual({
			weekday: 7,
			hour: 23,
			observedHours: 4,
			averageActors: 3.5,
		})
		expect(matrix[3][12].observedHours).toBe(0)
		expect(matrix[3][12].averageActors).toBeNull()
	})
})

describe("client versions", () => {
	const versions = [
		{ protocol: 774, label: "1.21.11" },
		{ protocol: 767, label: "1.21.1" },
	]

	test.each([
		["774", "1.21.11"],
		["767", "1.21.1"],
		["999", "999"],
	])("protocol %s reads as %s, never a guessed release", (value, label) => {
		expect(protocolLabelOf(value, versions)).toBe(label)
	})

	test("clientShareRows counts each value once, Unknown last, shares summing to one", () => {
		const answer: GameAnalyticsResponse = {
			from: absoluteRange.from,
			to: absoluteRange.to,
			elapsed_ms: 1,
			columns: [
				{ key: "client_brand", type: "group" },
				{ key: "players", type: "metric" },
			],
			rows: [
				[null, 12],
				["fabric", 30],
				["vanilla", 70],
				["", 3],
			],
		}
		const rows = clientShareRows(answer, "client_brand")
		expect(rows.map((row) => row.value)).toEqual(["vanilla", "fabric", null])
		expect(rows[2]?.players).toBe(15)
		expect(rows.reduce((sum, row) => sum + row.share, 0)).toBeCloseTo(1)
	})
})

describe("client query scope", () => {
	test("the network reads every join, and a server asks the server scope instead of a filter", () => {
		expect(clientTemplate(undefined, "platform")).not.toHaveProperty(
			"server_scope"
		)
		expect(clientTemplate(undefined, "platform")).not.toHaveProperty("filters")

		const scoped = clientTemplate(serverId, "platform")
		expect(scoped).toMatchObject({ server_scope: serverId })
		expect(scoped).not.toHaveProperty("filters")
	})
})

describe("ping sample", () => {
	test.each([
		["building", 0, "processing"],
		["partial", 0, "processing"],
		["ok", 0, "empty"],
		["partial", 2, "ready"],
		["ok", 2, "ready"],
	] as const)("status %s with %i groups is %s", (status, groupCount, state) => {
		const groups = Array.from({ length: groupCount }, () => ({
			actors: 40,
			samples: 40,
			p50: 20,
			p95: 50,
		}))
		expect(
			pingStateOf({
				status,
				event_name: "player_ping",
				property: "ping_ms",
				acquisition_dimension: "country",
				groups,
				truncated: false,
			})
		).toBe(state)
	})

	test("a thin group is too few, a group with enough samples shows its median and p95", () => {
		expect(
			pingFigureOf({
				actors: 3,
				samples: pingSampleFloor - 1,
				p50: 20,
				p95: 50,
			})
		).toEqual({
			state: "too_few",
		})
		expect(
			pingFigureOf({
				actors: 40,
				samples: pingSampleFloor,
				p50: 20,
				p95: 50,
			})
		).toEqual({
			state: "value",
			median: 20,
			p95: 50,
		})
	})

	test("the Unknown country is the last row whatever its size", () => {
		const rows = pingRowsOf([
			{ actors: 900, samples: 900, p50: 10, p95: 20 },
			{ value: "DE", actors: 5, samples: 50, p50: 37, p95: 90 },
		])
		expect(rows.map((row) => row.value)).toEqual(["DE", null])
	})
})
