import { describe, expect, test } from "bun:test"
import { readFileSync } from "node:fs"
import { join } from "node:path"
import layoutSizes from "./layout-sizes.json"
import { panelMinSizes, panelTypes, newPanel } from "./dashboards"

const backendSizes = JSON.parse(
	readFileSync(
		join(
			import.meta.dir,
			"../../../backend/src/main/resources/dashboard/layout-sizes.json"
		),
		"utf8"
	)
)

describe("layout sizes", () => {
	test("match the backend resource", () => {
		expect(layoutSizes).toEqual(backendSizes)
	})

	test("cover every panel type", () => {
		expect(Object.keys(layoutSizes).sort()).toEqual([...panelTypes].sort())
	})

	test("the constants read the shared numbers", () => {
		for (const type of panelTypes) {
			expect(panelMinSizes[type]).toEqual(layoutSizes[type].min)
			expect(newPanel(type, undefined).grid).toEqual(layoutSizes[type].default)
		}
	})
})
