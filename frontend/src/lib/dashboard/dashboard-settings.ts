import { z } from "zod"
import type { DraftContent } from "@/lib/dashboard/dashboard-draft"
import type { DashboardVariable } from "@/lib/dashboard/dashboards"
import { nameSchema } from "@/lib/format/slug"
import { actorIdField, keyPattern } from "@/lib/panels/property-keys"
import { isStorableTimePoint } from "@/lib/format/time-range"

export const maxVariables = 20

type SettingsErrors = { name?: string; from?: string; to?: string }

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
	return z
		.object({
			name: z
				.string()
				.trim()
				.min(1, "Enter a name.")
				.max(64, "Use at most 64 characters.")
				.regex(
					keyPattern,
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
			actorKind: z.string(),
			defaultValue: z.string(),
		})
		.superRefine((values, context) => {
			if (values.property === actorIdField && values.actorKind === "") {
				context.addIssue({
					code: "custom",
					path: ["actorKind"],
					message: "Choose the actor kind.",
				})
			}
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
		actorKind: variable?.actor_kind ?? "",
		defaultValue: variable?.default == null ? "" : String(variable.default),
	}
}

export function formToVariable(values: VariableFormValues): DashboardVariable {
	const variable: DashboardVariable = {
		name: values.name,
		property: values.property,
	}
	if (values.property === actorIdField) {
		variable.actor_kind = values.actorKind
	}
	if (values.label !== "") {
		variable.label = values.label
	}
	if (values.defaultValue !== "") {
		variable.default = values.defaultValue
	}
	return variable
}
