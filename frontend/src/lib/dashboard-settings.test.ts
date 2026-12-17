import { describe, expect, test } from "bun:test"
import type { DraftContent } from "./dashboard-draft"
import {
	formToVariable,
	settingsErrors,
	variableFormSchema,
	variableToForm,
} from "./dashboard-settings"

const content = (overrides: Partial<DraftContent> = {}): DraftContent => ({
	name: "Example",
	time: { from: "now-24h", to: "now" },
	refresh: "off",
	variables: [],
	panels: [],
	...overrides,
})

describe("settingsErrors", () => {
	test("accepts valid settings, including a fixed date and time", () => {
		expect(settingsErrors(content())).toEqual({})
		expect(
			settingsErrors(
				content({ time: { from: "2026-01-01T00:00:00Z", to: "now" } })
			)
		).toEqual({})
	})

	test("asks for a name", () => {
		expect(settingsErrors(content({ name: " " })).name).toBe("Enter a name.")
	})

	test("rejects range text the dashboard format does not allow", () => {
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
				actorKind: "generic",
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
