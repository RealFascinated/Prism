import { z } from "zod"
import { ApiError } from "@/lib/http/api-error"
import {
	DASHBOARD_SCHEMA_VERSION,
	type DashboardDefinition,
	panelTypes,
} from "@/lib/dashboard/dashboards"

const timePoint = z.string().min(1)

const placement = z.object({
	x: z.number().int(),
	y: z.number().int(),
	w: z.number().int(),
	h: z.number().int(),
})

const panelBase = {
	id: z.string().min(1),
	title: z.string(),
	grid: placement,
}

/**
 * The query fields the dashboard schema declares for a panel. `from` and `to` are left out: the time range supplies
 * them, so a stored panel that sets them is not a dashboard query.
 */
const dashboardQueryFields = new Set([
	"source",
	"event_name",
	"metric",
	"aggregation",
	"property",
	"group_by",
	"filters",
	"interval",
	"min_interval",
	"per",
	"value_buckets",
	"metrics",
	"inner",
	"order_by",
	"limit",
	"cohort",
	"actor_kind",
	"stream",
	"horizon_days",
	"acquisition_dimension",
	"acquisition_value",
])

const panelQuery = z
	.looseObject({ source: z.enum(["events", "usage", "metrics", "actors"]) })
	.superRefine((query, context) => {
		for (const field of Object.keys(query)) {
			if (!dashboardQueryFields.has(field)) {
				context.addIssue({
					code: "custom",
					path: [field],
					message: `Unknown query field ${field}`,
				})
			}
		}
	})

const panel = z.discriminatedUnion("type", [
	z.looseObject({
		...panelBase,
		type: z.enum(panelTypes),
		query: panelQuery,
		display: z.looseObject({ format: z.string() }),
	}),
	z.looseObject({
		...panelBase,
		type: z.literal("row"),
		collapsed: z.boolean(),
	}),
])

const definitionShape = z.looseObject({
	schema_version: z.literal(DASHBOARD_SCHEMA_VERSION),
	time: z.object({ from: timePoint, to: timePoint }),
	refresh: z.string(),
	variables: z
		.array(z.looseObject({ name: z.string().min(1), property: z.string() }))
		.optional(),
	panels: z.array(panel),
})

const parsed = new WeakMap<object, DashboardDefinition>()

/**
 * Checks the shape of a stored dashboard definition once; the result is cached per
 * object so repeated renders cost nothing. The API stores every definition with all schema
 * defaults filled in, so nothing is defaulted here: a document that is missing one (a row
 * without `collapsed`, a data panel without `query`) is rejected. Deeper fields are
 * validated by the API on save. The shape check covers every field the page reads before a
 * panel renders, so the result is cast to the full type without further checks.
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
	const definition = result.data as unknown as DashboardDefinition
	parsed.set(raw as object, definition)
	return definition
}
