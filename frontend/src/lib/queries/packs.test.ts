import { describe, expect, test } from "bun:test"
import type { ProjectType } from "../entities"
import { projectPackQuery, projectTypeLabel } from "./packs"

const projectTypes: ProjectType[] = [
	{ type: "generic", label: "Generic" },
	{ type: "minecraft", label: "Minecraft" },
]

describe("projectPackQuery key", () => {
	test("differs per project so one project's pack never serves another", () => {
		expect(projectPackQuery("server-a").queryKey).not.toEqual(
			projectPackQuery("server-b").queryKey
		)
	})

	test("is stable for the same project", () => {
		expect(projectPackQuery("server-a").queryKey).toEqual(
			projectPackQuery("server-a").queryKey
		)
	})
})

describe("projectTypeLabel", () => {
	test("shows the label of a listed type", () => {
		expect(projectTypeLabel(projectTypes, "minecraft")).toBe("Minecraft")
	})

	test("shows the raw name of a type the catalogue no longer lists", () => {
		expect(projectTypeLabel(projectTypes, "retired-game")).toBe("retired-game")
	})

	test("shows the raw name while the catalogue is still empty", () => {
		expect(projectTypeLabel([], "minecraft")).toBe("minecraft")
	})
})
