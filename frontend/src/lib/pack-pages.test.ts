import { describe, expect, test } from "bun:test"
import type { QueryClient } from "@tanstack/react-query"
import { isNotFound } from "@tanstack/react-router"
import { ListIcon } from "lucide-react"
import type { ProjectPack } from "./entities"
import {
	type PackPage,
	findPackPage,
	guardPackPage,
	registerPackPages,
} from "./pack-pages"

const testPage: PackPage = {
	id: "overview",
	label: "Overview",
	icon: ListIcon,
	to: "/$orgSlug/$projectSlug/players",
}

registerPackPages("test-game", [testPage])

/** A query client that answers only the pack query, recording the project each call asked for. */
function clientWithPack(pack: Partial<ProjectPack>, requested: string[] = []) {
	return {
		ensureQueryData: async (options: { queryKey: readonly unknown[] }) => {
			requested.push(String(options.queryKey[1]))
			return pack
		},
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

describe("findPackPage", () => {
	test("finds a page registered for its project type", () => {
		expect(findPackPage("test-game", "overview")).toBe(testPage)
	})

	test("does not find a page registered for another project type", () => {
		expect(findPackPage("generic", "overview")).toBeUndefined()
	})
})

describe("guardPackPage", () => {
	test("returns the registered page when the pack lists its ID", async () => {
		const client = clientWithPack({ type: "test-game", pages: ["overview"] })
		expect(await guardPackPage(client, "project-a", "overview")).toBe(testPage)
	})

	test("is not found when the pack does not list the page, even if a component is registered", async () => {
		const client = clientWithPack({ type: "test-game", pages: [] })
		expect(
			isNotFound(
				await rejectionOf(guardPackPage(client, "project-a", "overview"))
			)
		).toBe(true)
	})

	test("is not found when the pack lists a page no game registered", async () => {
		const client = clientWithPack({
			type: "test-game",
			pages: ["unregistered"],
		})
		expect(
			isNotFound(
				await rejectionOf(guardPackPage(client, "project-a", "unregistered"))
			)
		).toBe(true)
	})

	test("asks for the pack of the project in the route", async () => {
		const requested: string[] = []
		const client = clientWithPack(
			{ type: "test-game", pages: ["overview"] },
			requested
		)
		await guardPackPage(client, "project-b", "overview")
		expect(requested).toEqual(["project-b"])
	})
})
