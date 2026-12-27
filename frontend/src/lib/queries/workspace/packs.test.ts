import { describe, expect, test } from "bun:test"
import type { ProjectType } from "@/lib/project/entities"
import { projectTypeLabel } from "@/lib/queries/workspace/packs"

const projectTypes: ProjectType[] = [
	{ type: "generic", label: "Generic" },
	{ type: "minecraft", label: "Minecraft" },
]

describe("projectTypeLabel", () => {
	test("shows the label of a listed type and the raw name of a type the catalogue no longer lists", () => {
		expect(projectTypeLabel(projectTypes, "minecraft")).toBe("Minecraft")
		expect(projectTypeLabel(projectTypes, "retired-game")).toBe("retired-game")
	})
})
