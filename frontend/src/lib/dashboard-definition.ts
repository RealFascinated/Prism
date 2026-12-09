import { z } from "zod"
import { ApiError } from "./api-error"
import {
	DASHBOARD_SCHEMA_VERSION,
	type DashboardDefinition,
	panelTypes,
} from "./dashboards"

const timePoint = z.string().min(1)

const placement = z.object({
	x: z.number().int(),
	y: z.number().int(),
	w: z.number().int(),
	h: z.number().int(),
})

const panel = z.looseObject({
	id: z.string().min(1),
	title: z.string(),
	type: z.enum([...panelTypes, "row"]),
	grid: placement,
})

const definitionShape = z.looseObject({
	schema_version: z.literal(DASHBOARD_SCHEMA_VERSION),
	time: z.object({ from: timePoint, to: timePoint }),
	refresh: z.string().optional(),
	shared_crosshair: z.boolean().optional(),
	variables: z
		.array(z.looseObject({ name: z.string().min(1), property: z.string() }))
		.optional(),
	panels: z.array(panel),
})

const parsed = new WeakMap<object, DashboardDefinition>()

/**
 * Checks the required shape of a stored dashboard definition (schema version,
 * time range, panels with an id, type and grid) once; the result is cached per
 * object so repeated renders cost nothing. Deeper fields are validated by the API on save.
 *
 * @throws ApiError when the definition is unreadable, so the route error page shows the reason
 */
export function parseDashboardDefinition(raw: unknown): DashboardDefinition {
	if (typeof raw === "object" && raw !== null) {
		const cached = parsed.get(raw)
		if (cached) {
			return cached
		}
	}
	const result = definitionShape.safeParse(raw)
	if (!result.success) {
		throw new ApiError(
			422,
			"invalid_stored_definition",
			"This dashboard cannot be opened."
		)
	}
	// The shape check above covers every field the page reads before a panel renders.
	const definition = result.data as unknown as DashboardDefinition
	parsed.set(raw as object, definition)
	return definition
}
