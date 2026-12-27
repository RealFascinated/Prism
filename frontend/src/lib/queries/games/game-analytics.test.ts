import { describe, expect, test } from "bun:test"
import {
	type GameAnalyticsRequest,
	fetchGameAnalytics,
} from "@/lib/queries/games/game-analytics"

const request: GameAnalyticsRequest = {
	source: "actors",
	actor_kind: "player",
	stream: "network",
	horizon_days: [7],
	from: "2026-01-01T00:00:00.000Z",
	to: "2026-01-08T00:00:00.000Z",
}

describe("fetchGameAnalytics", () => {
	test("rejects when the response carries no data instead of returning empty results", async () => {
		const client = {
			POST: async () => ({
				error: { title: "Nope" },
				response: new Response(null, { status: 500 }),
			}),
		} as never
		await expect(
			fetchGameAnalytics("project-a", request, undefined, client)
		).rejects.toThrow()
	})
})
