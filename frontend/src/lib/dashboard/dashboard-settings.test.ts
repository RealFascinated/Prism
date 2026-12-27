import { describe, expect, test } from "bun:test"
import type { DraftContent } from "@/lib/dashboard/dashboard-draft"
import {
	formToVariable,
	settingsErrors,
	variableFormSchema,
	variableToForm,
} from "@/lib/dashboard/dashboard-settings"

const content = (overrides: Partial<DraftContent> = {}): DraftContent => ({
	name: "Example",
	time: { from: "now-24h", to: "now" },
	refresh: "off",
	variables: [],
	panels: [],
	...overrides,
})

describe("settingsErrors", () => {
	test("asks for a name", () => {
		expect(settingsErrors(content({ name: " " })).name).toBeDefined()
	})

	test("accepts the default settings and rejects range text the dashboard format does not allow", () => {
		expect(settingsErrors(content())).toEqual({})
		const errors = settingsErrors(
			content({ time: { from: "now/d", to: "tomorrow" } })
		)
		expect(errors.from).toBeDefined()
		expect(errors.to).toBeDefined()
	})
})

describe("variableFormSchema", () => {
	const valid = {
		name: "country",
		label: "",
		property: "country",
		eventName: "",
		actorKind: "",
		defaultValue: "",
	}

	test("needs an actor kind for an actor id property", () => {
		const actorVariable = { ...valid, property: "actor_id" }
		expect(variableFormSchema([]).safeParse(actorVariable).success).toBe(false)
		expect(
			variableFormSchema([]).safeParse({
				...actorVariable,
				actorKind: "actor",
			}).success
		).toBe(true)
	})

	test("rejects a taken or malformed name", () => {
		expect(variableFormSchema(["country"]).safeParse(valid).success).toBe(false)
		expect(
			variableFormSchema([]).safeParse({ ...valid, name: "my country" }).success
		).toBe(false)
	})
})

describe("variable form mapping", () => {
	test("round trips and omits empty optional fields", () => {
		const variable = { name: "country", property: "geo", default: "NL" }
		expect(formToVariable(variableToForm(variable))).toEqual(variable)
		expect(
			formToVariable(variableToForm({ name: "a", property: "b" }))
		).toEqual({
			name: "a",
			property: "b",
		})
	})
})
