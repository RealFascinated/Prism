import { describe, expect, test } from "bun:test"
import { actorKindsQuery } from "./actors"
import { queryKeys } from "./keys"

describe("actor query keys", () => {
	test("sit under the project key so project-wide invalidation reaches them", () => {
		expect(actorKindsQuery("project-a").queryKey.slice(0, 2)).toEqual([
			...queryKeys.project("project-a"),
		])
	})
})
