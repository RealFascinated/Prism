import { describe, expect, test } from "bun:test"
import { actorCoverageNotes, type ActorCoverage } from "./actor-coverage"

const readyCoverage: ActorCoverage = {
	revision: 3,
	status: "ready",
	gaps: [],
	history_from: "2026-01-01T00:00:00Z",
	settled_through: "2026-03-01",
}

describe("actorCoverageNotes", () => {
	test("an ordinary result says where its history starts", () => {
		expect(actorCoverageNotes(readyCoverage)).toEqual([
			"Observed since 2026-01-01",
		])
	})

	test("a result with no coverage has no notes", () => {
		expect(actorCoverageNotes(undefined)).toEqual([])
	})

	test("a building kind says so and shows no observed start", () => {
		expect(
			actorCoverageNotes({
				...readyCoverage,
				status: "building",
				history_from: undefined,
			})
		).toEqual(["History still building"])
	})

	test("provisional days, missing days and estimated sessions are listed", () => {
		expect(
			actorCoverageNotes({
				...readyCoverage,
				status: "partial",
				provisional_from: "2026-02-28",
				gaps: [{ from: "2025-12-30", to: "2025-12-31" }],
				estimated_sessions: 4,
				incomplete_sessions: 1,
			})
		).toEqual([
			"Observed since 2026-01-01",
			"Earlier days not observed",
			"Provisional from 2026-02-28",
			"2 days missing",
			"4 estimated",
			"1 incomplete",
		])
	})
})
