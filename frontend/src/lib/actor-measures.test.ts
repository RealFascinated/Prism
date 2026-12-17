import { describe, expect, test } from "bun:test"
import {
	actorFamilyOfMeasure,
	actorMeasureIds,
	isActorMeasure,
	isAdditiveActorMeasure,
	singleActorFamily,
} from "./actor-measures"
import { isAdditive } from "./aggregations"

describe("actor measures", () => {
	test("every measure belongs to a family", () => {
		for (const measure of actorMeasureIds) {
			expect(actorFamilyOfMeasure[measure]).toBeDefined()
		}
	})

	test("recognises actor names and not event aggregations", () => {
		expect(isActorMeasure("retention")).toBe(true)
		expect(isActorMeasure("count")).toBe(false)
		expect(isActorMeasure(undefined)).toBe(false)
	})

	test("only arrival counts and time totals add up over a range", () => {
		expect(isAdditiveActorMeasure("new_actors")).toBe(true)
		expect(isAdditiveActorMeasure("active_ms")).toBe(true)
		expect(isAdditiveActorMeasure("dau")).toBe(false)
		expect(isAdditiveActorMeasure("retention")).toBe(false)
		expect(isAdditive("dau")).toBe(false)
		expect(isAdditive("new_actors")).toBe(true)
	})

	test("a single family is needed, and every name must be an actor measure", () => {
		expect(singleActorFamily(["dau", "wau"])).toBe("daily")
		expect(singleActorFamily(["dau", "retention"])).toBeUndefined()
		expect(singleActorFamily(["dau", "count"])).toBeUndefined()
		expect(singleActorFamily([])).toBeUndefined()
	})
})
