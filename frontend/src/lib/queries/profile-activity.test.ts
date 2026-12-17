import { describe, expect, test } from "bun:test"
import type { ActorProfile } from "./actor-profile"
import {
	profileActivityOf,
	traitRowsOf,
	unknownTraitText,
} from "./profile-activity"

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
