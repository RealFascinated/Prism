import { z } from "zod"
import type { DraftContent } from "./dashboard-draft"
import type { DashboardVariable } from "./dashboards"
import { nameSchema } from "./slug"
import { variableNamePattern } from "./panel-form"
import { isStorableTimePoint } from "./time-range"

export const maxVariables = 20

export type SettingsErrors = { name?: string; from?: string; to?: string }

/** The plain-language problems in the dashboard-wide settings; empty when they can be saved. */
export function settingsErrors(content: DraftContent): SettingsErrors {
	const errors: SettingsErrors = {}
	const name = nameSchema.safeParse(content.name)
	if (!name.success) {
		errors.name = name.error.issues[0].message
	}
	if (!isStorableTimePoint(content.time.from)) {
		errors.from =
			"Use a time like now-24h, or a date and time like 2026-01-31T10:00:00Z."
	}
	if (!isStorableTimePoint(content.time.to)) {
		errors.to =
			"Use a time like now, or a date and time like 2026-01-31T10:00:00Z."
	}
	return errors
}

/** Zod schema for the variable form; `takenNames` are the other variables' names. */
export function variableFormSchema(takenNames: string[]) {
	return z.object({
		name: z
			.string()
			.trim()
			.min(1, "Enter a name.")
			.max(64, "Use at most 64 characters.")
			.regex(
				variableNamePattern,
				"Use letters, digits and underscores, not starting with a digit."
			)
			.refine(
				(name) => !takenNames.includes(name),
				"This name is already used."
			),
		label: z.string().trim().max(100, "Use at most 100 characters."),
		property: z
			.string()
			.trim()
			.min(1, "Choose a property.")
			.max(128, "Use at most 128 characters."),
		eventName: z.string().trim(),
		defaultValue: z.string(),
	})
}

export type VariableFormValues = z.infer<ReturnType<typeof variableFormSchema>>

export function variableToForm(
	variable: DashboardVariable | undefined
): VariableFormValues {
	return {
		name: variable?.name ?? "",
		label: variable?.label ?? "",
		property: variable?.property ?? "",
		eventName: "",
		defaultValue: variable?.default == null ? "" : String(variable.default),
	}
}

export function formToVariable(values: VariableFormValues): DashboardVariable {
	const variable: DashboardVariable = {
		name: values.name,
		property: values.property,
	}
	if (values.label !== "") {
		variable.label = values.label
	}
	if (values.defaultValue !== "") {
		variable.default = values.defaultValue
	}
	return variable
}
