import { describe, expect, test } from "bun:test"
import type { QueryClient } from "@tanstack/react-query"
import { isNotFound } from "@tanstack/react-router"
import { ListIcon } from "lucide-react"
import type { ProjectPack } from "@/lib/project/entities"
import {
	type PackPage,
	findPackPage,
	guardPackPage,
	registerPackPages,
} from "@/lib/games/pack-pages"

const testPage: PackPage = {
	id: "overview",
	label: "Overview",
	icon: ListIcon,
	to: "/$orgSlug/$projectSlug/players",
}

registerPackPages("test-game", [testPage])

/** A query client that answers only the pack query, with the pack each project id has. */
function clientWithPacks(packsByProject: Record<string, Partial<ProjectPack>>) {
	return {
		ensureQueryData: async (options: { queryKey: readonly unknown[] }) =>
			packsByProject[String(options.queryKey[1])],
	} as unknown as QueryClient
}

async function rejectionOf(promise: Promise<unknown>): Promise<unknown> {
	try {
		await promise
	} catch (error) {
		return error
	}
	throw new Error("expected the guard to reject")
}

describe("guardPackPage", () => {
	test("is not found when the pack does not list the page, or lists one no game registered", async () => {
		const unlisted = clientWithPacks({
			"project-a": { type: "test-game", pages: [] },
		})
		expect(
			isNotFound(
				await rejectionOf(guardPackPage(unlisted, "project-a", "overview"))
			)
		).toBe(true)

		const unregistered = clientWithPacks({
			"project-a": { type: "test-game", pages: ["unregistered"] },
		})
		expect(
			isNotFound(
				await rejectionOf(
					guardPackPage(unregistered, "project-a", "unregistered")
				)
			)
		).toBe(true)
	})

	test("resolves the page against the pack of the project in the route", async () => {
		const client = clientWithPacks({
			"project-a": { type: "test-game", pages: [] },
			"project-b": { type: "test-game", pages: ["overview"] },
		})
		expect(await guardPackPage(client, "project-b", "overview")).toBe(testPage)
	})
})

test("regression: the project route registers the Minecraft pages", async () => {
	await import("@/routes/_app/$orgSlug/$projectSlug/route")
	expect(findPackPage("minecraft", "network")).toBeDefined()
})
