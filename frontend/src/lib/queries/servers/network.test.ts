import { QueryClient, QueryObserver } from "@tanstack/react-query"
import { describe, expect, test } from "bun:test"
import { ApiError } from "@/lib/http/api-error"
import type { GameAnalyticsResponse } from "@/lib/queries/games/game-analytics"
import {
	type PresenceRequestOptions,
	pinOf,
	presenceQuery,
	presenceRequest,
	presenceRetry,
	thirtyDayPeakOptions,
} from "@/lib/queries/servers/network"

const now = Date.UTC(2026, 11, 17, 12)
const serverId = "019b1d12-7947-7aff-8112-3ae88fabc922"
const pin = {
	asOf: "2026-12-17T11:00:00.000Z",
	historyFrom: "2026-10-01T00:00:00.000Z",
	snapshotRevision: 42,
}

function options(
	overrides: Partial<PresenceRequestOptions>
): PresenceRequestOptions {
	return {
		template: {
			source: "actors",
			actor_kind: "player",
			filters: [{ property: "server", op: "eq", value: serverId }],
		},
		range: { from: "now-7d", to: "now" },
		presence: { measure: "retained_reach" },
		...overrides,
	}
}

describe("presenceRequest", () => {
	test("the 30-day peak ends at the pinned instant even on a later refresh", () => {
		const request = presenceRequest(
			thirtyDayPeakOptions(serverId, pin),
			new Date(now)
		)
		expect(request.from).toBe("2026-11-17T11:00:00.000Z")
		expect(request.to).toBe(pin.asOf)
		expect(request.server_scope).toBe(serverId)
	})

	test("resolves the range at the query time and carries the server filter", () => {
		const request = presenceRequest(options({}), new Date(now))

		expect(request.from).toBe("2026-12-10T12:00:00.000Z")
		expect(request.to).toBe("2026-12-17T12:00:00.000Z")
		expect(request.filters).toEqual([
			{ property: "server", op: "eq", value: serverId },
		])
	})

	test("pins the instant and the snapshot revision when a pin is given", () => {
		const request = presenceRequest(options({ pin }), new Date(now))

		expect(request.presence).toEqual({
			measure: "retained_reach",
			as_of: pin.asOf,
			snapshot_revision: pin.snapshotRevision,
		})
	})
})

describe("presenceRetry", () => {
	test("never retries a moved snapshot, since the same request fails again", () => {
		const moved = new ApiError(409, "presence_snapshot_moved", "moved")

		expect(presenceRetry(0, moved)).toBe(false)
	})

	test("retries a transient failure twice", () => {
		const transient = new ApiError(503, "query_unavailable", "unavailable")

		expect(presenceRetry(0, transient)).toBe(true)
		expect(presenceRetry(1, transient)).toBe(true)
		expect(presenceRetry(2, transient)).toBe(false)
	})
})

describe("pinOf", () => {
	test("is absent while the history is still building", () => {
		const building = {
			presence: { measure: "presence_series", status: "building" },
		} as GameAnalyticsResponse

		expect(pinOf(building)).toBeUndefined()
	})

	test("reads the instant, history start and revision of an answer", () => {
		const answered = {
			presence: {
				measure: "presence_series",
				status: "ok",
				as_of: pin.asOf,
				history_from: pin.historyFrom,
				snapshot_revision: pin.snapshotRevision,
			},
		} as GameAnalyticsResponse

		expect(pinOf(answered)).toEqual(pin)
	})
})

test("regression: a refresh leaves a pinned answer alone, so it never re-reads a moved snapshot", () => {
	const client = new QueryClient()
	const pinned = presenceQuery("project", thirtyDayPeakOptions(serverId, pin))
	client.setQueryData(pinned.queryKey, {
		from: pin.historyFrom,
		to: pin.asOf,
		elapsed_ms: 10,
	})
	const observer = new QueryObserver(client, pinned)
	const unsubscribe = observer.subscribe(() => undefined)
	void client.invalidateQueries({ queryKey: pinned.queryKey })
	expect(client.getQueryState(pinned.queryKey)?.fetchStatus).toBe("idle")
	unsubscribe()
	client.clear()
})

test("regression: a snapshot refresh keeps the last peak visible only within its server and project", () => {
	const client = new QueryClient()
	const initial = presenceQuery("project", thirtyDayPeakOptions(serverId, pin))
	const answer = { from: pin.historyFrom, to: pin.asOf, elapsed_ms: 10 }
	client.setQueryData(initial.queryKey, answer)
	const observer = new QueryObserver(client, initial)
	const nextPin = {
		...pin,
		asOf: "2026-12-17T12:00:00.000Z",
		snapshotRevision: 43,
	}
	const next = thirtyDayPeakOptions(serverId, nextPin)
	observer.setOptions(presenceQuery("project", next))
	expect(observer.getCurrentResult().data).toEqual(answer)
	observer.setOptions(presenceQuery("other", next))
	expect(observer.getCurrentResult().data).toBeUndefined()
	observer.setOptions(
		presenceQuery("project", thirtyDayPeakOptions(undefined, nextPin))
	)
	expect(observer.getCurrentResult().data).toBeUndefined()
	client.clear()
})
