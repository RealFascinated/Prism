import { describe, expect, test } from "bun:test"
import {
	isAdditiveActorMeasure,
	singleActorFamily,
} from "@/lib/panels/actor-measures"
import { isAdditive } from "@/lib/panels/aggregations"

describe("actor measures", () => {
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
