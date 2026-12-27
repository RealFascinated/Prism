import {
	type DashboardDefinition,
	type DashboardPanel,
	type DashboardVariable,
	type DashboardViewSearch,
	type DataPanel,
	isRow,
} from "@/lib/dashboard/dashboards"
import { actorIdField } from "@/lib/panels/property-keys"
import { rangeFromSearch, type TimeRange } from "@/lib/format/time-range"

type PanelFilter = NonNullable<DataPanel["query"]["filters"]>[number]

/** The `${name}` text a filter value uses to read a dashboard variable. */
export function variableToken(name: string) {
	return `\${${name}}`
}

const variableReferencePattern = /^\$\{([A-Za-z_][A-Za-z0-9_]*)\}$/

/**
 * The variable a filter value reads, or null when the value is not a `${name}` reference.
 * Trims first, so padding a form leaves around a value still reads its variable; substitution
 * matches the stored value as written.
 */
export function variableNameIn(value: string): string | null {
	return variableReferencePattern.exec(value.trim())?.[1] ?? null
}

function readsVariable(filter: PanelFilter, name: string) {
	return (
		typeof filter.value === "string" && variableNameIn(filter.value) === name
	)
}

function allFiltersOf(query: DataPanel["query"]) {
	return [...(query.filters ?? []), ...(query.cohort?.filters ?? [])]
}

/**
 * Whether an events query reads `actor_id` (grouped by, a property, a metric column, a filter,
 * a cohort filter or the inner query), so it has to name the actor kind those ids belong to.
 */
export function queryReadsActorId(query: DataPanel["query"]) {
	if (query.source === "metrics" || query.source === "usage") {
		return false
	}
	const readsFilter = (filters: { property: string }[] | undefined) =>
		filters?.some((filter) => filter.property === actorIdField) ?? false
	return (
		query.group_by?.includes(actorIdField) === true ||
		query.property === actorIdField ||
		query.metrics?.some((metric) => metric.property === actorIdField) ===
			true ||
		readsFilter(query.filters) ||
		readsFilter(query.cohort?.filters) ||
		query.inner?.group_by.includes(actorIdField) === true ||
		query.inner?.property === actorIdField
	)
}

/** How many panels read the variable in a filter or a cohort filter. */
export function countVariableUses(
	panels: DashboardPanel[],
	variableName: string
) {
	return panels.filter(
		(panel) =>
			!isRow(panel) &&
			allFiltersOf(panel.query).some((filter) =>
				readsVariable(filter, variableName)
			)
	).length
}

/** Points every filter and cohort filter that reads the old variable name at the new one. */
export function renameVariableUses(
	panels: DashboardPanel[],
	oldName: string,
	newName: string
): DashboardPanel[] {
	const rename = (filters: PanelFilter[]) =>
		filters.map((filter) =>
			readsVariable(filter, oldName)
				? { ...filter, value: variableToken(newName) }
				: filter
		)
	return panels.map((panel) => {
		if (isRow(panel) || countVariableUses([panel], oldName) === 0) {
			return panel
		}
		const { filters, cohort } = panel.query
		return {
			...panel,
			query: {
				...panel.query,
				...(filters ? { filters: rename(filters) } : {}),
				...(cohort?.filters
					? { cohort: { ...cohort, filters: rename(cohort.filters) } }
					: {}),
			},
		}
	})
}

/** The value a variable has right now: the viewer's choice, else the definition's default. */
function variableValue(
	variable: DashboardVariable,
	chosen: Partial<Record<string, string>>
): string {
	const picked = chosen[variable.name]
	if (picked !== undefined) {
		return picked
	}
	return variable.default == null ? "" : String(variable.default)
}

/**
 * Fills `${name}` filter values from the variables. A variable with no value
 * drops its filter, so "no choice" means every value. A `gt` or `lt` filter whose
 * variable is not a number drops its filter the same way.
 */
export function substituteVariables(
	query: DataPanel["query"],
	values: Partial<Record<string, string>>
): DataPanel["query"] {
	const cohort = query.cohort
	if (!query.filters && !cohort?.filters) {
		return query
	}
	return {
		...query,
		...(query.filters
			? { filters: substituteFilters(query.filters, values) }
			: {}),
		...(cohort?.filters
			? {
					cohort: {
						...cohort,
						filters: substituteFilters(cohort.filters, values),
					},
				}
			: {}),
	}
}

function substituteFilters<TFilter extends { op: string; value?: unknown }>(
	filters: TFilter[],
	values: Partial<Record<string, string>>
): TFilter[] {
	return filters.flatMap((filter) => {
		const match =
			typeof filter.value === "string"
				? variableReferencePattern.exec(filter.value)
				: null
		if (!match) {
			return [filter]
		}
		const value = values[match[1]]
		if (value === undefined || value === "") {
			return []
		}
		if (filter.op === "in") {
			return [{ ...filter, value: [value] }]
		}
		if (filter.op === "gt" || filter.op === "lt") {
			const number = Number(value)
			return Number.isFinite(number) ? [{ ...filter, value: number }] : []
		}
		return [{ ...filter, value }]
	})
}

/** What the page shows for a dashboard and the URL: the range, refresh choice and variable values. */
export function resolveDashboardView(
	content: Pick<DashboardDefinition, "time" | "variables"> & {
		refresh?: string
	},
	search: DashboardViewSearch,
	now: Date
) {
	const timeRange: TimeRange = rangeFromSearch(search, content.time, now)
	const refresh = search.refresh ?? content.refresh ?? "off"
	const chosen = search.vars ?? {}
	const variableValues = Object.fromEntries(
		(content.variables ?? []).map((variable) => [
			variable.name,
			variableValue(variable, chosen),
		])
	)
	return { timeRange, refresh, variableValues }
}
