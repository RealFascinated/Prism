import { describe, expect, test } from "bun:test"
import {
	gameAnalyticsQuery,
	type GameAnalyticsRequest,
	fetchGameAnalytics,
} from "./game-analytics"

const request: GameAnalyticsRequest = {
	source: "actors",
	actor_kind: "player",
	stream: "network",
	horizon_days: [7],
	from: "2026-01-01T00:00:00.000Z",
	to: "2026-01-08T00:00:00.000Z",
}

type RecordedCall = {
	path: string
	init: { params: { path: { projectId: string } }; signal?: AbortSignal }
}

/** A client that answers every query with an empty result and records the calls it receives. */
function recordingClient(calls: RecordedCall[]) {
	return {
		POST: async (path: string, init: RecordedCall["init"]) => {
			calls.push({ path, init })
			return { data: { rows: [] }, response: new Response() }
		},
	} as never
}

describe("gameAnalyticsQuery key", () => {
	test("differs per project so one project's results never serve another", () => {
		expect(gameAnalyticsQuery("project-a", request).queryKey).not.toEqual(
			gameAnalyticsQuery("project-b", request).queryKey
		)
	})

	test("differs when the range moves", () => {
		expect(gameAnalyticsQuery("project-a", request).queryKey).not.toEqual(
			gameAnalyticsQuery("project-a", {
				...request,
				to: "2026-01-09T00:00:00.000Z",
			}).queryKey
		)
	})

	test("differs per stream, kind, horizon and filters", () => {
		const base = gameAnalyticsQuery("project-a", request).queryKey
		expect(
			gameAnalyticsQuery("project-a", { ...request, stream: "proxy" }).queryKey
		).not.toEqual(base)
		expect(
			gameAnalyticsQuery("project-a", { ...request, actor_kind: "bot" })
				.queryKey
		).not.toEqual(base)
		expect(
			gameAnalyticsQuery("project-a", { ...request, horizon_days: [30] })
				.queryKey
		).not.toEqual(base)
		expect(
			gameAnalyticsQuery("project-a", {
				...request,
				filters: [{ property: "country", op: "eq", value: "GB" }],
			}).queryKey
		).not.toEqual(base)
	})

	test("is stable for the same request", () => {
		expect(gameAnalyticsQuery("project-a", request).queryKey).toEqual(
			gameAnalyticsQuery("project-a", { ...request }).queryKey
		)
	})
})

describe("fetchGameAnalytics", () => {
	test("posts to the route's project, never a project in the body", async () => {
		const calls: RecordedCall[] = []
		await fetchGameAnalytics(
			"project-a",
			request,
			undefined,
			recordingClient(calls)
		)
		expect(calls[0]?.path).toBe("/api/v1/projects/{projectId}/query")
		expect(calls[0]?.init.params.path.projectId).toBe("project-a")
	})

	test("passes the cancellation signal so a navigation can abort the request", async () => {
		const calls: RecordedCall[] = []
		const controller = new AbortController()
		await fetchGameAnalytics(
			"project-a",
			request,
			controller.signal,
			recordingClient(calls)
		)
		expect(calls[0]?.init.signal).toBe(controller.signal)
	})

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
