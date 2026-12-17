import { describe, expect, spyOn, test } from "bun:test"
import { QueryClient } from "@tanstack/react-query"
import type { api } from "../api"
import { ApiError } from "../api-error"
import { actorKindsQuery, saveActorKind } from "./actors"
import { queryKeys } from "./keys"

/** A fake client whose PUT answers like the backend: `data` on success, `error` with the status otherwise. */
function fakeClient(status: number, data?: unknown, error?: unknown) {
	return {
		PUT: async () => ({
			data,
			error,
			response: new Response(null, { status }),
		}),
	} as unknown as Pick<typeof api, "PUT">
}

describe("saveActorKind invalidation", () => {
	test("reloads the project's queries after a successful save", async () => {
		const client = fakeClient(200, {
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
		const client = fakeClient(409, undefined, {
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
})

describe("actor query keys", () => {
	test("sit under the project key so project-wide invalidation reaches them", () => {
		expect(actorKindsQuery("project-a").queryKey.slice(0, 2)).toEqual([
			...queryKeys.project("project-a"),
		])
	})
})
