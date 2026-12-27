import { describe, expect, test } from "bun:test"
import type { ActorProfile } from "@/lib/queries/players/actor-profile"
import {
	profileActivityOf,
	playtimeOf,
	visitTotals,
	traitRowsOf,
	unknownTraitText,
} from "@/lib/queries/players/profile-activity"

const observedAt = "2026-12-01T00:00:00Z"

/**
 * A profile with the given activity block.
 *
 * @param activity the activity block, or undefined for an actor without sessions
 */
function profileWith(activity?: ActorProfile["activity"]): ActorProfile {
	return { observed_at: observedAt, traits: {}, activity }
}

describe("profileActivityOf", () => {
	test("an actor without sessions has no activity and no figures", () => {
		const activity = profileActivityOf(profileWith())
		expect(activity.state).toBe("none")
		expect(activity.figures.sessions).toBeNull()
	})

	test("an incomplete history shows its state and no figures, even when the answer has numbers", () => {
		const activity = profileActivityOf(
			profileWith({ status: "building", sessions: 4, connected_ms: 9000 })
		)
		expect(activity.state).toBe("building")
		expect(activity.figures.connectedMs).toBeNull()
		expect(activity.figures.sessions).toBeNull()
	})

	test("a complete history with no activity-reporting stream leaves active time unknown", () => {
		const activity = profileActivityOf(
			profileWith({ status: "ok", sessions: 2, connected_ms: 5000 })
		)
		expect(activity.state).toBe("ok")
		expect(activity.figures.sessions).toBe(2)
		expect(activity.figures.activeMs).toBeNull()
	})
})

describe("traitRowsOf", () => {
	test("lists traits in key order with values as plain text", () => {
		const rows = traitRowsOf({
			name: "<b>Steve</b>",
			role: null,
			brand: { vanilla: true },
			build: 3,
		})
		expect(rows).toEqual([
			{ key: "brand", value: '{"vanilla":true}' },
			{ key: "build", value: "3" },
			{ key: "name", value: "<b>Steve</b>" },
			{ key: "role", value: unknownTraitText },
		])
	})
})

test("regression playtime groups by UTC day, zeros offline gaps and counts consecutive days only once", () => {
	const result = playtimeOf({
		from: "2026-12-01T23:30:00Z",
		to: "2026-12-05T00:00:00Z",
		hours: [
			{ start: "2026-12-01T23:00:00Z", connected_ms: 100 },
			{ start: "2026-12-02T00:00:00Z", connected_ms: 50, active_ms: 0 },
			{ start: "2026-12-02T17:00:00Z", connected_ms: 100, active_ms: 10 },
			{ start: "2026-12-04T08:00:00Z", connected_ms: 200, active_ms: 0 },
		],
	})
	expect(result.connected).toEqual([100, 150, 0, 200])
	expect(result.active).toEqual([null, 10, 0, 0])
	expect([result.days, result.current, result.longest]).toEqual([3, 1, 2])
})

test("open and clipped sessions count toward playtime but not completed session lengths", () => {
	const visit = {
		started_at: observedAt,
		ended_at: "2026-12-01T00:01:00Z",
		connected_ms: 60000,
		reason: "quit",
		estimated: false,
		incomplete: false,
	}
	expect(
		visitTotals([
			visit,
			{ ...visit, reason: "open", connected_ms: 90000 },
			{ ...visit, incomplete: true, connected_ms: 20000 },
		])
	).toEqual({ connected: 170000, active: null, average: 60000, longest: 60000 })
})
