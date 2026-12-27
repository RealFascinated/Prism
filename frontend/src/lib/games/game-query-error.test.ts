import { describe, expect, test } from "bun:test"
import { ApiError } from "@/lib/http/api-error"
import {
	gameQueryErrorMessage,
	genericGameQueryError,
} from "@/lib/games/game-query-error"

describe("gameQueryErrorMessage", () => {
	test("regression: an internal problem code never shows its raw detail", () => {
		const error = new ApiError(
			400,
			"unknown_actor_kind",
			"actor_kind is not enabled for this project"
		)

		expect(gameQueryErrorMessage(error)).toBe(
			"Nothing has been recorded for this page yet."
		)
	})

	test.each([
		[
			"an unmapped problem code",
			new ApiError(500, "db_timeout", "pool exhausted"),
		],
		["a problem without a code", new ApiError(500, undefined, "raw detail")],
		["a network failure", new TypeError("Failed to fetch")],
	])("shows the generic message for %s", (_label, error) => {
		expect(gameQueryErrorMessage(error)).toBe(genericGameQueryError)
	})
})
