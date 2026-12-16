import { afterEach, describe, expect, mock, spyOn, test } from "bun:test"
import { QueryClient } from "@tanstack/react-query"
import type { api } from "../api"
import { ApiError } from "../api-error"
import { actorKindsQuery, saveActorKind } from "./actors"
import { queryKeys } from "./keys"

/** A fake client whose PUT answers like the backend: `data` on success, `error` with the status otherwise. */
function fakeClient(status: number, data?: unknown, error?: unknown) {
	const put = mock(async (_path: string, _init: unknown) => ({
		data,
		error,
		response: new Response(null, { status }),
	}))
	return { client: { PUT: put } as unknown as Pick<typeof api, "PUT">, put }
}

/** The path parameters and body of the first PUT the fake client received. */
function firstPutInit(put: ReturnType<typeof fakeClient>["put"]) {
	const [, init] = put.mock.calls[0] as unknown as [
		string,
		{ params: { path: unknown }; body: unknown },
	]
	return init
}

afterEach(() => {
	mock.restore()
})

describe("saveActorKind request", () => {
	test("sends the preset and expectedRevision 0 to enable a kind", async () => {
		const { client, put } = fakeClient(200, {
			kind: "player",
			revision: 1,
			pending: false,
		})

		await saveActorKind(
			new QueryClient(),
			"project-a",
			"player",
			{ preset: "player", expectedRevision: 0 },
			client
		)

		expect(put.mock.calls[0]?.[0]).toBe(
			"/api/v1/projects/{projectId}/actor-kinds/{kind}"
		)
		expect(firstPutInit(put).params.path).toEqual({
			projectId: "project-a",
			kind: "player",
		})
		expect(firstPutInit(put).body).toEqual({
			preset: "player",
			expectedRevision: 0,
		})
	})

	test("sends the loaded revision when staging new rules", async () => {
		const { client, put } = fakeClient(200, {
			kind: "player",
			revision: 4,
			pending: true,
		})

		await saveActorKind(
			new QueryClient(),
			"project-a",
			"player",
			{ expectedRevision: 3, rules: { kind: "player", label: "Player" } },
			client
		)

		expect(firstPutInit(put).body).toEqual({
			expectedRevision: 3,
			rules: { kind: "player", label: "Player" },
		})
	})
})

describe("saveActorKind invalidation", () => {
	test("reloads the project's queries after a successful save", async () => {
		const { client } = fakeClient(200, {
			kind: "player",
			revision: 1,
			pending: false,
		})
		const queryClient = new QueryClient()
		const invalidateSpy = spyOn(
			queryClient,
			"invalidateQueries"
		).mockResolvedValue(undefined)

		await saveActorKind(
			queryClient,
			"project-a",
			"player",
			{ preset: "player", expectedRevision: 0 },
			client
		)

		expect(invalidateSpy).toHaveBeenCalledTimes(1)
		expect(invalidateSpy).toHaveBeenCalledWith({
			queryKey: queryKeys.project("project-a"),
		})
	})

	test("reloads the project's queries on version_conflict and rethrows it", async () => {
		const { client } = fakeClient(409, undefined, {
			code: "version_conflict",
			detail: "Changed elsewhere",
		})
		const queryClient = new QueryClient()
		const invalidateSpy = spyOn(
			queryClient,
			"invalidateQueries"
		).mockResolvedValue(undefined)

		const failure: unknown = await saveActorKind(
			queryClient,
			"project-a",
			"player",
			{ expectedRevision: 2, rules: { kind: "player" } },
			client
		).catch((error: unknown) => error)

		expect(failure).toBeInstanceOf(ApiError)
		expect((failure as ApiError).code).toBe("version_conflict")
		expect((failure as ApiError).status).toBe(409)
		expect(invalidateSpy).toHaveBeenCalledWith({
			queryKey: queryKeys.project("project-a"),
		})
	})

	test("leaves the project's queries alone when the rules are rejected", async () => {
		const { client } = fakeClient(400, undefined, {
			code: "invalid_actor_kind",
			detail: "Rules are not valid",
		})
		const queryClient = new QueryClient()
		const invalidateSpy = spyOn(
			queryClient,
			"invalidateQueries"
		).mockResolvedValue(undefined)

		const failure: unknown = await saveActorKind(
			queryClient,
			"project-a",
			"player",
			{ expectedRevision: 0, rules: { kind: "player" } },
			client
		).catch((error: unknown) => error)

		expect((failure as ApiError).code).toBe("invalid_actor_kind")
		expect(invalidateSpy).not.toHaveBeenCalled()
	})
})

describe("actor query keys", () => {
	test("differ per project so one project's kinds never serve another", () => {
		expect(actorKindsQuery("project-a").queryKey).not.toEqual(
			actorKindsQuery("project-b").queryKey
		)
	})

	test("sit under the project key so project-wide invalidation reaches them", () => {
		expect(actorKindsQuery("project-a").queryKey.slice(0, 2)).toEqual([
			...queryKeys.project("project-a"),
		])
	})
})
