import { describe, expect, test } from "bun:test"
import type { GameAnalyticsRequest, GameAnalyticsResponse } from "./game-analytics"

import {
	cohortTemplate,
	dailyTemplate,
	entrantGroups,
	groupLabelOf,
	isBuilding,
	isEntryUnobserved,
	isPlayerKindEnabled,
	numberOrNull,
	partialHistoryNotice,
	playerMetric,
	playerQuery,
	retentionFigure,
	seriesValues,
	sessionTemplate,
	tableFigures,
	withInstants,
} from "./players"

type RequestFilter = NonNullable<GameAnalyticsRequest["filters"]>[number]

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

	test("a daily series is read in UTC days and a session table has no interval", () => {
		expect(dailyTemplate([playerMetric.dau], undefined).interval).toBe("1d")
		expect(
			sessionTemplate([playerMetric.sessions], undefined)
		).not.toHaveProperty("interval")
	})
})

describe("server filter", () => {
	test("the network has no filter, so every stream and server counts", () => {
		expect(dailyTemplate([playerMetric.dau], undefined)).not.toHaveProperty(
			"filters"
		)
		expect(cohortTemplate(undefined)).not.toHaveProperty("filters")
	})

	test("a server narrows every template to that server's players", () => {
		const filters: RequestFilter[] = [{ property: "server", op: "eq", value: serverId }]
		expect(dailyTemplate([playerMetric.dau], serverId).filters).toEqual(filters)
		expect(sessionTemplate([playerMetric.sessions], serverId).filters).toEqual(filters)
		expect(cohortTemplate(serverId, "country").filters).toEqual(filters)
	})

	test("the acquisition dimension is only sent when grouping", () => {
		expect(cohortTemplate(undefined)).not.toHaveProperty(
			"acquisition_dimension"
		)
		expect(cohortTemplate(undefined, "country").acquisition_dimension).toBe(
			"country"
		)
	})
})

describe("partial coverage", () => {
	test("a partial history names the days that are not counted", () => {
		expect(partialHistoryNotice(answerWith("partial"))).toBe(
			"Days before the retained history are not counted."
		)
	})

	test("a ready history has no notice", () => {
		expect(partialHistoryNotice(answerWith("ready"))).toBeUndefined()
	})

	test("a building history is reported as building, not as empty", () => {
		expect(isBuilding(answerWith("building"))).toBe(true)
		expect(isBuilding(answerWith("ready"))).toBe(false)
	})
})

describe("disabled preset", () => {
	test("a project that does not enable players has no player kind", () => {
		expect(isPlayerKindEnabled([{ kind: "bot" }])).toBe(false)
		expect(isPlayerKindEnabled([])).toBe(false)
	})

	test("an enabled player kind is found among the project's kinds", () => {
		expect(isPlayerKindEnabled([{ kind: "bot" }, { kind: "player" }])).toBe(
			true
		)
	})
})

describe("project switch", () => {
	test("the same template and range in another project is a different query", () => {
		const template = dailyTemplate([playerMetric.dau], undefined)
		expect(playerQuery("project-a", template, absoluteRange).queryKey).not.toEqual(
			playerQuery("project-b", template, absoluteRange).queryKey
		)
	})

	test("a changed server filter is a different query", () => {
		expect(
			playerQuery("project-a", dailyTemplate([playerMetric.dau], undefined), absoluteRange)
				.queryKey
		).not.toEqual(
			playerQuery(
				"project-a",
				dailyTemplate([playerMetric.dau], serverId),
				absoluteRange
			).queryKey
		)
	})
})

describe("null ratios and unknown values", () => {
	test("an unknown figure is null, never zero", () => {
		expect(numberOrNull(undefined)).toBeNull()
		expect(numberOrNull(Number.NaN)).toBeNull()
		expect(numberOrNull(0)).toBe(0)
	})

	test("a series keeps unknown buckets as null", () => {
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

	test("an empty cohort has unknown retention, not 0%", () => {
		expect(
			retentionFigure({ cohortSize: 0, retention: null, immatureCohorts: 0 })
		).toEqual({ state: "unknown" })
	})

	test("an immature cohort is pending, not 0%", () => {
		expect(
			retentionFigure({ cohortSize: 40, retention: null, immatureCohorts: 2 })
		).toEqual({ state: "pending" })
	})

	test("a mature cohort shows its return rate", () => {
		expect(
			retentionFigure({ cohortSize: 4, retention: 0.5, immatureCohorts: 0 })
		).toEqual({ state: "value", value: 0.5 })
	})
})

describe("acquisition groups", () => {
	const countryAnswer = answerWith("ready", {
		columns: [
			{ key: "country", type: "group" },
			{ key: "horizon", type: "group" },
			{ key: "cohort_size", type: "metric" },
			{ key: "retained_actors", type: "metric" },
			{ key: "retention", type: "metric" },
			{ key: "immature_cohorts", type: "metric" },
		],
		rows: [
			["DE", 7, 106, 32, 0.3, 0],
			["unknown", 7, 12, 1, null, 0],
		],
	})

	test("unknown is its own row, labelled Unknown", () => {
		const groups = entrantGroups(countryAnswer, "country")
		expect(groups.map((group) => group.group)).toEqual(["DE", "unknown"])
		expect(groupLabelOf("unknown")).toBe("Unknown")
		expect(groupLabelOf("unattributed")).toBe("Unattributed")
	})

	test("a missing entry reporter is detected when every entrant is unknown", () => {
		expect(isEntryUnobserved(entrantGroups(countryAnswer, "country"))).toBe(
			false
		)
		expect(
			isEntryUnobserved([
				{ group: "unknown", cohortSize: 9, retention: null, immatureCohorts: 0 },
			])
		).toBe(true)
		expect(isEntryUnobserved([])).toBe(false)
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
