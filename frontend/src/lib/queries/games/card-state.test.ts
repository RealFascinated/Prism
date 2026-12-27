import { describe, expect, test } from "bun:test"
import { type CardQuery, cardQueryState } from "@/lib/queries/games/card-state"

const failure = new Error("query failed")
const noRefetch = () => undefined

describe("cardQueryState", () => {
	test("regression: a card gated on a failed query is not loading and shows the failure", () => {
		const upstream: CardQuery = {
			data: undefined,
			isPending: false,
			error: failure,
			refetch: noRefetch,
		}
		const gated: CardQuery = {
			data: undefined,
			isPending: true,
			error: null,
			refetch: noRefetch,
		}

		const state = cardQueryState([upstream, gated])

		expect(state.pending).toBe(false)
		expect(state.error).toBe(failure)
		expect(state.unavailable).toBe(true)
	})

	test("a failed refresh keeps the loaded figures and retries only the failed query", () => {
		const refetched: string[] = []
		const refreshed: CardQuery = {
			data: [1],
			isPending: false,
			error: failure,
			refetch: () => refetched.push("refreshed"),
		}
		const healthy: CardQuery = {
			data: [2],
			isPending: false,
			error: null,
			refetch: () => refetched.push("healthy"),
		}

		const state = cardQueryState([healthy, refreshed])
		state.onRetry()

		expect(state.unavailable).toBe(false)
		expect(refetched).toEqual(["refreshed"])
	})

	test("stays loading while its queries load and none has failed", () => {
		const loading: CardQuery = {
			data: undefined,
			isPending: true,
			error: null,
			refetch: noRefetch,
		}
		const loaded: CardQuery = {
			data: [],
			isPending: false,
			error: null,
			refetch: noRefetch,
		}

		const state = cardQueryState([loaded, loading])

		expect(state.pending).toBe(true)
		expect(state.error).toBeUndefined()
	})
})
