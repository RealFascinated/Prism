import { describe, expect, test } from "bun:test"
import {
	type DataPanel,
	type PanelDisplay,
	isRow,
	newPanel,
} from "./dashboards"
import { countVariableUses, renameVariableUses } from "./dashboard-variables"
import {
	formToPanelChanges,
	metricKeyFor,
	newMetric,
	type PanelFormValues,
	panelFormSchema,
	panelToForm,
	reconcileAggregations,
	switchSource,
} from "./panel-form"
import { dataPanel } from "./test-support"

const basePanel = (query: DataPanel["query"]): DataPanel => ({
	...dataPanel("p", { x: 0, y: 0, w: 12, h: 8 }, "timeseries"),
	title: "Signups",
	query,
})

const baseValues = (): PanelFormValues => ({
	title: "Signups",
	description: "",
	type: "timeseries",
	source: "events",
	metric: "",
	eventName: "signup",
	aggregation: "count",
	property: "",
	groupBy: [],
	filters: [],
	interval: "auto",
	minInterval: "none",
	per: "1m",
	multiSeries: false,
	metrics: [],
	groupLabels: {},
	orderBy: "",
	orderDirection: "desc",
	limit: "",
	cohortEvent: "",
	cohortFilters: [],
	actorKind: "",
	stream: "",
	horizonDays: "",
	acquisitionDimension: "",
	acquisitionGroup: "all",
	acquisitionValue: "",
	thresholds: [],
	reduce: "last",
	format: "default",
	decimals: "",
	yMin: "",
	yMax: "",
	valueFormat: "none",
	donut: true,
	legend: "top",
	smooth: false,
	showValues: "none",
	maxSlices: "",
	seriesName: "",
	valueBuckets: "40",
	colorScale: "blue",
	valueLabels: [],
})

describe("panelToForm and formToPanelChanges", () => {
	test("round trips a panel with an event name", () => {
		const panel = basePanel({
			event_name: "signup",
			aggregation: "sum",
			property: "amount",
			group_by: ["country"],
			filters: [
				{ property: "plan", op: "eq", value: "pro" },
				{ property: "country", op: "in", value: ["NL", "DE"] },
				{ property: "amount", op: "gt", value: 5 },
			],
			interval: "1h",
		})
		const changes = formToPanelChanges(panelToForm(panel))
		expect(changes).toEqual({
			title: "Signups",
			type: "timeseries",
			query: panel.query,
		})
	})

	test("an all-events panel shows an empty event name and no hidden filter", () => {
		const panel = basePanel({
			aggregation: "count",
			filters: [{ property: "event_name", op: "neq", value: "" }],
			interval: "auto",
		})
		const form = panelToForm(panel)
		expect(form.eventName).toBe("")
		expect(form.filters).toEqual([])
		expect(formToPanelChanges(form).query).toEqual(panel.query)
	})

	test("keeps a filter on event_name instead of adding the all-events filter", () => {
		const values: PanelFormValues = {
			...baseValues(),
			eventName: "",
			filters: [{ property: "event_name", op: "starts_with", value: "page_" }],
		}
		const { query } = formToPanelChanges(values)
		expect(query.event_name).toBeUndefined()
		expect(query.filters).toEqual([
			{ property: "event_name", op: "starts_with", value: "page_" },
		])
	})

	test("drops the property when the aggregation does not read one", () => {
		const { query } = formToPanelChanges({
			...baseValues(),
			aggregation: "unique_actors",
			property: "amount",
		})
		expect(query.property).toBeUndefined()
	})

	test("variables stay as ${name} text for every operator", () => {
		const { query } = formToPanelChanges({
			...baseValues(),
			filters: [
				{ property: "country", op: "in", value: "${country}" },
				{ property: "amount", op: "gt", value: "${min}" },
			],
		})
		expect(query.filters).toEqual([
			{ property: "country", op: "in", value: "${country}" },
			{ property: "amount", op: "gt", value: "${min}" },
		])
	})

	test("splits a list for in and trims the title", () => {
		const { title, query } = formToPanelChanges({
			...baseValues(),
			title: "  Hello ",
			filters: [{ property: "country", op: "in", value: "NL, DE ,," }],
		})
		expect(title).toBe("Hello")
		expect(query.filters?.[0].value).toEqual(["NL", "DE"])
	})

	test("omits empty optional parts", () => {
		const { query } = formToPanelChanges(baseValues())
		expect(query).toEqual({
			event_name: "signup",
			aggregation: "count",
			interval: "auto",
		})
	})
})

describe("panelFormSchema", () => {
	const messages = (values: PanelFormValues) => {
		const result = panelFormSchema.safeParse(values)
		return result.success
			? []
			: result.error.issues.map(
					(issue) => `${issue.path.join(".")}: ${issue.message}`
				)
	}

	test("accepts a valid form", () => {
		expect(messages(baseValues())).toEqual([])
	})

	test("asks for a title", () => {
		expect(messages({ ...baseValues(), title: " " })).toEqual([
			"title: Enter a title.",
		])
	})

	test("unique needs a property", () => {
		expect(messages({ ...baseValues(), aggregation: "unique" })).toEqual([
			"property: Choose the property to count unique values of.",
		])
	})

	test("limits group by to three and filters to ten", () => {
		const groupBy = ["a", "b", "c", "d"]
		expect(messages({ ...baseValues(), groupBy })[0]).toContain("groupBy")
		const filters = Array.from({ length: 11 }, () => ({
			property: "a",
			op: "eq" as const,
			value: "x",
		}))
		expect(messages({ ...baseValues(), filters })[0]).toContain("filters")
	})

	test("rejects repeated group-by fields", () => {
		expect(messages({ ...baseValues(), groupBy: ["a", "a"] })).toEqual([
			"groupBy: Each group-by property can be used once.",
		])
	})

	test("gt and lt need a number or a variable", () => {
		const filter = (value: string) => ({
			...baseValues(),
			filters: [{ property: "amount", op: "gt" as const, value }],
		})
		expect(messages(filter("abc"))).toEqual([
			"filters.0.value: Enter a number.",
		])
		expect(messages(filter("12.5"))).toEqual([])
		expect(messages(filter("${min}"))).toEqual([])
	})

	test("in needs at least one value", () => {
		expect(
			messages({
				...baseValues(),
				filters: [{ property: "a", op: "in", value: " , " }],
			})
		).toEqual(["filters.0.value: Enter at least one value."])
	})

	test("an event name and an event_name filter are exclusive", () => {
		expect(
			messages({
				...baseValues(),
				filters: [{ property: "event_name", op: "eq", value: "x" }],
			})[0]
		).toContain("eventName")
	})

	test("rejects property names the backend would reject", () => {
		expect(
			messages({
				...baseValues(),
				groupBy: ["1bad"],
			})[0]
		).toContain("groupBy.0")
	})
})

const ownerTable = (): DataPanel => ({
	id: "first_things",
	title: "First things new players do",
	type: "table",
	grid: { x: 0, y: 0, w: 12, h: 8 },
	query: {
		event_name: "first-action",
		group_by: ["action"],
		metrics: [
			{ key: "players", aggregation: "unique_actors" },
			{ key: "reached", aggregation: "share_of_cohort" },
			{
				key: "median",
				aggregation: "p50",
				property: "player_playtime_active_ms",
			},
		],
		order_by: { by: "players", direction: "desc" },
		limit: 15,
		cohort: {
			event_name: "player-quit",
			filters: [
				{ property: "lifetime_sessions", op: "eq", value: "1" },
				{ property: "is_staff", op: "eq", value: "false" },
			],
		},
	},
	display: {
		columns: {
			action: { label: "First action" },
			players: { label: "Players" },
			reached: { label: "Reached", format: "percent", decimals: 1 },
			median: {
				label: "Median active minutes",
				format: "duration_ms",
				decimals: 1,
			},
		},
		value_format: "humanize",
		value_labels: { daily_claim: "Daily bonus" },
	},
})

describe("table panels", () => {
	test("round trips the table form with its display", () => {
		const panel = ownerTable()
		const form = panelToForm(panel)
		expect(form.metrics.map((metric) => metric.key)).toEqual([
			"players",
			"reached",
			"median",
		])
		expect(form.metrics[2]).toMatchObject({
			label: "Median active minutes",
			format: "duration_ms",
			decimals: "1",
		})
		expect(form.groupLabels).toEqual({ action: "First action" })
		expect(form.cohortEvent).toBe("player-quit")
		expect(form.valueFormat).toBe("humanize")
		expect(panelFormSchema.safeParse(form).success).toBe(true)
		const changes = formToPanelChanges(form)
		expect(changes.query).toEqual(panel.query)
		expect(changes.display).toEqual(panel.display)
	})

	test("a single-aggregation table becomes one value column", () => {
		const form = panelToForm({
			...basePanel({
				event_name: "signup",
				aggregation: "sum",
				property: "amount",
				group_by: ["country"],
			}),
			type: "table",
		})
		expect(form.metrics).toEqual([
			{
				key: "value",
				label: "",
				aggregation: "sum",
				property: "amount",
				per: "1m",
				format: "default",
				decimals: "",
				thresholds: [],
			},
		])
		expect(formToPanelChanges(form).query.metrics).toEqual([
			{ key: "value", aggregation: "sum", property: "amount" },
		])
		expect(formToPanelChanges(form).query.aggregation).toBeUndefined()
	})

	test("a chart keeps the aggregation and gets no table fields", () => {
		const form = {
			...panelToForm(ownerTable()),
			type: "timeseries" as const,
			aggregation: "count" as const,
		}
		const { query, display } = formToPanelChanges(form)
		expect(query.metrics).toBeUndefined()
		expect(query.limit).toBeUndefined()
		expect(query.aggregation).toBe("count")
		expect(display).toEqual({
			value_format: "humanize",
			value_labels: { daily_claim: "Daily bonus" },
		})
	})

	test("needs a column and unique column names", () => {
		const table = { ...panelToForm(ownerTable()) }
		const result = (values: PanelFormValues) => {
			const parsed = panelFormSchema.safeParse(values)
			return parsed.success ? [] : parsed.error.issues.map((i) => i.message)
		}
		expect(result({ ...table, orderBy: "", metrics: [] })).toEqual([
			"Add at least one column.",
		])
		expect(
			result({
				...table,
				orderBy: "",
				metrics: [table.metrics[0], { ...table.metrics[1], key: "players" }],
			})
		).toEqual(["Use a different name for this column."])
	})

	test("limits columns to eight and filters to ten with the cohort's", () => {
		const table = panelToForm(ownerTable())
		const metrics = Array.from({ length: 9 }, (_, index) => ({
			...table.metrics[0],
			key: `column_${index}`,
		}))
		expect(panelFormSchema.safeParse({ ...table, metrics }).success).toBe(false)
		const filter = { property: "a", op: "eq" as const, value: "x" }
		const filters = Array.from({ length: 9 }, () => filter)
		expect(
			panelFormSchema.safeParse({
				...table,
				filters,
				cohortFilters: [filter, filter],
			}).success
		).toBe(false)
		expect(
			panelFormSchema.safeParse({ ...table, filters, cohortFilters: [filter] })
				.success
		).toBe(true)
	})

	test("rejects a share of cohort outside tables", () => {
		expect(
			panelFormSchema.safeParse({
				...baseValues(),
				aggregation: "share_of_cohort",
			}).success
		).toBe(false)
	})

	test("order by must name a column or group", () => {
		const table = panelToForm(ownerTable())
		expect(
			panelFormSchema.safeParse({ ...table, orderBy: "action" }).success
		).toBe(true)
		expect(
			panelFormSchema.safeParse({ ...table, orderBy: "nope" }).success
		).toBe(false)
	})
})

describe("multi-aggregation time series", () => {
	const percentiles = () =>
		basePanel({
			event_name: "request",
			interval: "5m",
			group_by: ["route"],
			metrics: [
				{ key: "p50", aggregation: "p50", property: "ms" },
				{ key: "p95", aggregation: "p95", property: "ms" },
			],
		})

	test("round trips the series list with interval and group by", () => {
		const form = panelToForm(percentiles())
		expect(form.multiSeries).toBe(true)
		expect(form.metrics.map((metric) => metric.key)).toEqual(["p50", "p95"])
		expect(panelFormSchema.safeParse(form).success).toBe(true)
		const { query } = formToPanelChanges(form, percentiles().query)
		expect(query.metrics).toEqual(percentiles().query.metrics)
		expect(query.aggregation).toBeUndefined()
		expect(query.interval).toBe("5m")
		expect(query.group_by).toEqual(["route"])
		expect(query.property).toBeUndefined()
	})

	test("a single-aggregation time series stays single", () => {
		const form = panelToForm(basePanel({ aggregation: "count" }))
		expect(form.multiSeries).toBe(false)
		expect(formToPanelChanges(form).query.metrics).toBeUndefined()
	})

	test("switching to several aggregations drops the single one", () => {
		const form = {
			...baseValues(),
			multiSeries: true,
			metrics: [newMetric("p95", [])],
		}
		const { query } = formToPanelChanges(form)
		expect(query.aggregation).toBeUndefined()
		expect(query.metrics?.[0].aggregation).toBe("p95")
		expect(query.interval).toBe("auto")
	})

	test("series labels land in the display columns", () => {
		const form = panelToForm(percentiles())
		form.metrics[0].label = "Median"
		expect(formToPanelChanges(form).display?.columns).toEqual({
			p50: { label: "Median" },
		})
	})

	test("needs one to eight series with unique keys", () => {
		const base = { ...panelToForm(percentiles()) }
		expect(panelFormSchema.safeParse({ ...base, metrics: [] }).success).toBe(
			false
		)
		const [first] = base.metrics
		expect(
			panelFormSchema.safeParse({ ...base, metrics: [first, first] }).success
		).toBe(false)
		const nine = Array.from({ length: 9 }, (_, index) => ({
			...first,
			key: `series_${index}`,
		}))
		expect(panelFormSchema.safeParse({ ...base, metrics: nine }).success).toBe(
			false
		)
		const eight = nine.slice(0, 8)
		expect(panelFormSchema.safeParse({ ...base, metrics: eight }).success).toBe(
			true
		)
	})

	test("rejects table-only aggregations", () => {
		const base = panelToForm(percentiles())
		const result = panelFormSchema.safeParse({
			...base,
			metrics: [{ ...base.metrics[0], aggregation: "last_seen" }],
		})
		expect(result.success).toBe(false)
	})

	test("a usage panel never gets series", () => {
		const form = {
			...baseValues(),
			multiSeries: true,
			metrics: [newMetric("count", [])],
		}
		const { query } = formToPanelChanges(form, { source: "usage" } as never)
		expect(query.metrics).toBeUndefined()
	})
})

describe("column keys", () => {
	test("make a slug from the name and stay unique", () => {
		expect(metricKeyFor("Median active minutes", [])).toBe(
			"median_active_minutes"
		)
		expect(metricKeyFor("Players", ["players"])).toBe("players_2")
		expect(metricKeyFor("1st place", [])).toBe("column_1st_place")
		expect(metricKeyFor("???", [])).toBe("column")
	})

	test("a new column is named after its aggregation", () => {
		expect(newMetric("unique_actors", ["unique_actors"])).toMatchObject({
			key: "unique_actors_2",
			label: "Unique actors",
		})
	})
})

describe("variable helpers", () => {
	const panels = [
		basePanel({
			event_name: "x",
			aggregation: "count",
			filters: [{ property: "country", op: "eq", value: "${country}" }],
		}),
		basePanel({ event_name: "y", aggregation: "count" }),
	]

	test("counts panels that read a variable", () => {
		expect(countVariableUses(panels, "country")).toBe(1)
		expect(countVariableUses(panels, "other")).toBe(0)
	})

	test("renames references", () => {
		const next = renameVariableUses(panels, "country", "region")
		const first = next[0]
		if (isRow(first)) {
			throw new Error("expected a data panel")
		}
		expect(first.query.filters?.[0].value).toBe("${region}")
		expect(next[1]).toBe(panels[1])
	})
})

describe("thresholds", () => {
	const rules = [
		{ op: "lt" as const, value: 15, color: "red" as const },
		{ op: "gte" as const, value: 19.5, color: "green" as const },
	]

	test("a stat panel keeps its colour rules through the form", () => {
		const panel = {
			id: "p1",
			title: "TPS",
			type: "stat" as const,
			grid: { x: 0, y: 0, w: 6, h: 4 },
			query: { event_name: "tps", aggregation: "avg" as const },
			display: { thresholds: rules },
		}
		const form = panelToForm(panel)
		expect(form.thresholds).toEqual([
			{ op: "lt", value: "15", color: "red" },
			{ op: "gte", value: "19.5", color: "green" },
		])
		expect(formToPanelChanges(form).display).toEqual({ thresholds: rules })
	})

	test("a table column keeps its colour rules and no rules leave no display", () => {
		const panel = {
			id: "t1",
			title: "Servers",
			type: "table" as const,
			grid: { x: 0, y: 0, w: 12, h: 8 },
			query: {
				metrics: [{ key: "tps", aggregation: "avg" as const, property: "tps" }],
			},
			display: { columns: { tps: { thresholds: rules } } },
		}
		const form = panelToForm(panel)
		expect(form.metrics[0]?.thresholds).toHaveLength(2)
		expect(formToPanelChanges(form).display).toEqual(panel.display)
		const cleared = {
			...form,
			metrics: [{ ...form.metrics[0], thresholds: [] }],
		}
		expect(formToPanelChanges(cleared).display).toBeUndefined()
	})
})

describe("y axis", () => {
	test("round trips min and max on a time-series panel", () => {
		const panel = {
			...basePanel({ event_name: "signup", aggregation: "count" }),
			display: { y_axis: { min: 0, max: 50.5 } },
		}
		const form = panelToForm(panel)
		expect(form).toMatchObject({ yMin: "0", yMax: "50.5" })
		expect(formToPanelChanges(form).display).toEqual(panel.display)
	})

	test("empty ends are left out and an empty axis is no display", () => {
		const form = { ...baseValues(), yMin: "-5" }
		expect(formToPanelChanges(form).display).toEqual({ y_axis: { min: -5 } })
		expect(formToPanelChanges(baseValues()).display).toBeUndefined()
	})

	test("a display name round-trips on a chart without groups", () => {
		const panel = {
			...basePanel({ event_name: "signup", aggregation: "count" }),
			display: { series_name: "Signups" },
		}
		const form = panelToForm(panel)
		expect(form.seriesName).toBe("Signups")
		expect(formToPanelChanges(form).display).toEqual(panel.display)
		expect(
			formToPanelChanges({ ...form, seriesName: "" }).display
		).toBeUndefined()
	})

	test("a display name is dropped with groups or on other panel types", () => {
		const form = { ...baseValues(), seriesName: "Signups" }
		expect(
			formToPanelChanges({ ...form, groupBy: ["platform"] }).display
		).toBeUndefined()
		expect(
			formToPanelChanges({ ...form, type: "stat" as const }).display
		).toBeUndefined()
	})

	test("stat panels never keep an axis", () => {
		const form = { ...baseValues(), type: "stat" as const, yMin: "1" }
		expect(formToPanelChanges(form).display).toBeUndefined()
	})

	test("rejects non-numbers and a minimum that is not below the maximum", () => {
		const issues = (yMin: string, yMax: string) =>
			panelFormSchema
				.safeParse({ ...baseValues(), yMin, yMax })
				.error?.issues.map((issue) => issue.path[0]) ?? []
		expect(issues("a", "")).toEqual(["yMin"])
		expect(issues("", "x")).toEqual(["yMax"])
		expect(issues("5", "5")).toEqual(["yMax"])
		expect(issues("1", "5")).toEqual([])
		expect(issues("", "")).toEqual([])
	})
})

describe("value formats", () => {
	test("a panel format and decimals round trip", () => {
		const panel = {
			...basePanel({ event_name: "signup", aggregation: "count" }),
			display: { format: "bytes" as const, decimals: 2 },
		}
		const form = panelToForm(panel)
		expect(form).toMatchObject({ format: "bytes", decimals: "2" })
		expect(formToPanelChanges(form).display).toEqual(panel.display)
	})

	test("a table keeps its panel format and decimals next to its columns", () => {
		const panel = ownerTable()
		panel.display = {
			...panel.display,
			format: "short_si",
			decimals: 1,
			columns: { median: { format: "duration_ms" } },
		}
		const form = panelToForm(panel)
		expect(form).toMatchObject({ format: "short_si", decimals: "1" })
		const display = formToPanelChanges(form).display
		expect(display).toMatchObject({ format: "short_si", decimals: 1 })
		expect(display?.columns?.median).toEqual({ format: "duration_ms" })
	})

	test("every new format id is accepted by the form", () => {
		for (const id of ["cpu_cores", "ratio", "datetime_s", "bytes_per_day"]) {
			expect(
				panelFormSchema.safeParse({ ...baseValues(), format: id }).success
			).toBe(true)
		}
		expect(
			panelFormSchema.safeParse({ ...baseValues(), format: "nope" }).success
		).toBe(false)
	})

	test("the default choice and empty decimals leave no display", () => {
		expect(formToPanelChanges(baseValues()).display).toBeUndefined()
	})

	test("rejects decimals outside 0 to 10", () => {
		const parse = (decimals: string) =>
			panelFormSchema.safeParse({ ...baseValues(), decimals }).success
		expect(parse("10")).toBe(true)
		expect(parse("0")).toBe(true)
		expect(parse("11")).toBe(false)
		expect(parse("1.5")).toBe(false)
		expect(parse("-1")).toBe(false)
	})
})

describe("empty decimals", () => {
	test("a panel without decimals loads as empty and validates", () => {
		const form = panelToForm(
			basePanel({ event_name: "signup", aggregation: "count" })
		)
		expect(form.decimals).toBe("")
		expect(form.format).toBe("default")
		expect(panelFormSchema.safeParse(form).success).toBe(true)
		expect(formToPanelChanges(form).display).toBeUndefined()
	})

	test("a table column without decimals validates", () => {
		const form = panelToForm(ownerTable())
		expect(form.metrics[0]).toMatchObject({ format: "default", decimals: "" })
		expect(panelFormSchema.safeParse(form).success).toBe(true)
	})
})

describe("pie panels", () => {
	const piePanel = (display?: DataPanel["display"]): DataPanel => ({
		...basePanel({
			event_name: "signup",
			metrics: [{ key: "value", aggregation: "count" }],
			group_by: ["plan"],
		}),
		type: "pie",
		display,
	})

	test("smooth round trips on a time-series panel and is dropped when off", () => {
		const smoothPanel: DataPanel = {
			...piePanel(),
			type: "timeseries",
			display: { smooth: true },
		}
		const form = panelToForm(smoothPanel)
		expect(form.smooth).toBe(true)
		expect(formToPanelChanges(form).display?.smooth).toBe(true)
		const straight = formToPanelChanges({ ...form, smooth: false })
		expect(straight.display?.smooth).toBeUndefined()
		const bar = formToPanelChanges({ ...form, type: "bar" })
		expect(bar.display?.smooth).toBeUndefined()
	})

	test("a default pie round trips without display options", () => {
		const form = panelToForm(piePanel())
		expect(form).toMatchObject({
			donut: true,
			legend: "bottom",
			showValues: "none",
			maxSlices: "",
		})
		expect(panelFormSchema.safeParse(form).success).toBe(true)
		const changes = formToPanelChanges(form)
		expect(changes.type).toBe("pie")
		expect(changes.display).toBeUndefined()
		expect(changes.query).toEqual({
			event_name: "signup",
			metrics: [{ key: "value", aggregation: "count" }],
			group_by: ["plan"],
		})
	})

	test("a pie metric keeps its key, aggregation, property, order and limit", () => {
		const form = panelToForm({
			...piePanel(),
			query: {
				event_name: "player_join",
				group_by: ["version"],
				metrics: [{ key: "players", aggregation: "unique_actors" }],
				order_by: { by: "players", direction: "asc" },
				limit: 5,
			},
		})
		expect(form).toMatchObject({
			aggregation: "unique_actors",
			orderBy: "players",
			orderDirection: "asc",
			limit: "5",
		})
		expect(panelFormSchema.safeParse(form).success).toBe(true)
		expect(formToPanelChanges(form).query).toMatchObject({
			metrics: [{ key: "players", aggregation: "unique_actors" }],
			order_by: { by: "players", direction: "asc" },
			limit: 5,
		})
		expect(
			formToPanelChanges({
				...form,
				aggregation: "sum",
				property: "amount",
			}).query.metrics
		).toEqual([{ key: "players", aggregation: "sum", property: "amount" }])
	})

	test("a new pie starts as a whole-range count metric", () => {
		expect(newPanel("pie", "signup").query).toEqual({
			event_name: "signup",
			metrics: [{ key: "value", aggregation: "count" }],
		})
	})

	test("a pie never saves a series aggregation or interval", () => {
		const { query } = formToPanelChanges(panelToForm(piePanel()))
		expect(query.aggregation).toBeUndefined()
		expect(query.interval).toBeUndefined()
		expect(query.property).toBeUndefined()
	})

	test("a pie limit is a whole number up to the row maximum", () => {
		const issues = (limit: string) =>
			panelFormSchema
				.safeParse({ ...panelToForm(piePanel()), limit })
				.error?.issues.map((issue) => issue.path[0])
		expect(issues("0")).toEqual(["limit"])
		expect(issues("1000")).toEqual(["limit"])
		expect(issues("10")).toBeUndefined()
	})

	test("pie options round trip", () => {
		const display = {
			donut: false,
			legend: "right",
			show_values: "both",
			max_slices: 5,
			format: "bytes",
		} as const
		const form = panelToForm(piePanel(display))
		expect(form).toMatchObject({
			donut: false,
			legend: "right",
			showValues: "both",
			maxSlices: "5",
			format: "bytes",
		})
		expect(formToPanelChanges(form).display).toEqual(display)
	})

	test("a legend round trips on charts, and the default is not saved", () => {
		const chart = (display?: PanelDisplay) =>
			panelToForm({ ...piePanel(display), type: "timeseries" })
		expect(chart().legend).toBe("top")
		expect(formToPanelChanges(chart()).display).toBeUndefined()
		const hidden = chart({ legend: "hidden" })
		expect(hidden.legend).toBe("hidden")
		expect(formToPanelChanges(hidden).display).toEqual({ legend: "hidden" })
		expect(
			formToPanelChanges({ ...chart(), legend: "bottom" }).display
		).toEqual({ legend: "bottom" })
		expect(
			formToPanelChanges({ ...panelToForm(piePanel()), legend: "top" }).display
		).toEqual({
			legend: "top",
		})
	})

	test("pie options are dropped from other panel types", () => {
		const form = {
			...panelToForm(piePanel()),
			type: "stat" as const,
			donut: false,
			legend: "hidden" as const,
			showValues: "value" as const,
			maxSlices: "3",
		}
		expect(formToPanelChanges(form).display).toBeUndefined()
	})

	test("a pie needs exactly one group-by", () => {
		const issues = (groupBy: string[]) =>
			panelFormSchema
				.safeParse({ ...panelToForm(piePanel()), groupBy })
				.error?.issues.map((issue) => issue.path[0])
		expect(issues([])).toEqual(["groupBy"])
		expect(issues(["plan", "country"])).toEqual(["groupBy"])
		expect(issues(["plan"])).toBeUndefined()
	})

	test("the most slices is a whole number from 2 to 20", () => {
		const issues = (maxSlices: string) =>
			panelFormSchema
				.safeParse({ ...panelToForm(piePanel()), maxSlices })
				.error?.issues.map((issue) => issue.path[0])
		expect(issues("1")).toEqual(["maxSlices"])
		expect(issues("21")).toEqual(["maxSlices"])
		expect(issues("2.5")).toEqual(["maxSlices"])
		expect(issues("20")).toBeUndefined()
		expect(issues("")).toBeUndefined()
	})
})

describe("heatmap panels", () => {
	const heatmapPanel = (): DataPanel => ({
		id: "latency",
		title: "Latency",
		type: "heatmap",
		grid: { x: 0, y: 0, w: 12, h: 8 },
		query: {
			source: "metrics",
			metric: "http_latency_ms",
			value_buckets: 30,
			interval: "auto",
		},
		display: { color_scale: "green", format: "milliseconds" },
	})

	test("round trips through the form", () => {
		const panel = heatmapPanel()
		const values = panelToForm(panel)
		expect(values).toMatchObject({ valueBuckets: "30", colorScale: "green" })
		expect(panelFormSchema.safeParse(values).success).toBe(true)
		const changes = formToPanelChanges(values, panel.query)
		expect(changes.query).toEqual(panel.query)
		expect(changes.display).toEqual(panel.display)
	})

	test("the default colour is left out of the display", () => {
		const values = {
			...panelToForm(heatmapPanel()),
			colorScale: "blue" as const,
		}
		expect(formToPanelChanges(values).display).toEqual({
			format: "milliseconds",
		})
	})

	test("needs a metric and a whole number of ranges within the limits", () => {
		const issues = (changes: object) =>
			panelFormSchema
				.safeParse({ ...panelToForm(heatmapPanel()), ...changes })
				.error?.issues.map((issue) => issue.path[0])
		expect(issues({ valueBuckets: "1" })).toEqual(["valueBuckets"])
		expect(issues({ valueBuckets: "101" })).toEqual(["valueBuckets"])
		expect(issues({ valueBuckets: "2.5" })).toEqual(["valueBuckets"])
		expect(issues({ metric: "" })).toEqual(["metric"])
		expect(issues({ source: "events" })).toContain("source")
		expect(issues({ valueBuckets: "40" })).toBeUndefined()
	})
})

describe("editing keeps what the form does not show", () => {
	test("keeps inner and source when a panel is applied", () => {
		const inner = {
			group_by: ["actor_id"],
			aggregation: "count" as const,
		}
		const query = {
			event_name: "purchase",
			aggregation: "avg" as const,
			inner,
		} as DataPanel["query"]
		const changes = formToPanelChanges(panelToForm(basePanel(query)), query)
		expect(changes.query.inner).toEqual(inner)
	})

	test("a usage panel stays a usage query without an all-events filter", () => {
		const query = {
			source: "usage",
			aggregation: "sum",
			property: "events",
		} as DataPanel["query"]
		const changes = formToPanelChanges(
			panelToForm({ ...basePanel(query), type: "stat" }),
			query
		)
		expect(changes.query.source).toBe("usage")
		expect(changes.query.filters).toBeUndefined()
		expect(changes.query.event_name).toBeUndefined()
	})

	test("a stat with metrics round-trips as metrics", () => {
		const query = {
			event_name: "signup",
			metrics: [{ key: "actors", aggregation: "unique_actors" }],
		} as DataPanel["query"]
		const panel = { ...basePanel(query), type: "stat" as const }
		const changes = formToPanelChanges(panelToForm(panel), query)
		expect(changes.query.metrics).toEqual([
			{ key: "actors", aggregation: "unique_actors" },
		])
		expect(changes.query.aggregation).toBeUndefined()
		expect(changes.query.interval).toBeUndefined()
		expect(changes.display?.reduce).toBeUndefined()
	})

	test("share of cohort survives in a stat and a pie", () => {
		const cohort = { event_name: "signup" }
		const statQuery = {
			event_name: "purchase",
			cohort,
			metrics: [{ key: "reached", aggregation: "share_of_cohort" }],
		} as DataPanel["query"]
		const stat = { ...basePanel(statQuery), type: "stat" as const }
		const form = panelToForm(stat)
		expect(form.aggregation).toBe("share_of_cohort")
		expect(panelFormSchema.safeParse(form).success).toBe(true)
		expect(formToPanelChanges(form, statQuery).query.metrics?.[0]).toEqual({
			key: "reached",
			aggregation: "share_of_cohort",
		})
		const pieQuery = { ...statQuery, group_by: ["plan"] }
		const pieForm = panelToForm({ ...basePanel(pieQuery), type: "pie" })
		expect(
			formToPanelChanges(pieForm, pieQuery).query.metrics?.[0].aggregation
		).toBe("share_of_cohort")
	})

	test("a series panel still rejects share of cohort", () => {
		const form = { ...baseValues(), aggregation: "share_of_cohort" as const }
		expect(panelFormSchema.safeParse(form).success).toBe(false)
	})
})

describe("cohort filter variables", () => {
	const cohortPanel = (): DataPanel =>
		basePanel({
			event_name: "purchase",
			aggregation: "count",
			cohort: {
				event_name: "signup",
				filters: [{ property: "region", op: "eq", value: "${region}" }],
			},
		})

	test("counts and renames variables used in cohort filters", () => {
		expect(countVariableUses([cohortPanel()], "region")).toBe(1)
		const [renamed] = renameVariableUses([cohortPanel()], "region", "area")
		expect(
			isRow(renamed) ? null : renamed.query.cohort?.filters?.[0].value
		).toBe("${area}")
	})
})

describe("stat reduce", () => {
	const statValues = (
		aggregation: PanelFormValues["aggregation"],
		reduce: PanelFormValues["reduce"]
	) => ({
		...baseValues(),
		type: "stat" as const,
		aggregation,
		reduce,
	})

	test("rejects sum and avg for an aggregation that cannot be added up", () => {
		for (const reduce of ["sum", "avg"] as const) {
			const result = panelFormSchema.safeParse(
				statValues("unique_actors", reduce)
			)
			expect(result.success).toBe(false)
			expect(result.error?.issues[0].path).toEqual(["reduce"])
		}
	})

	test("accepts them for count and sum, and first, last, min, max for any", () => {
		expect(panelFormSchema.safeParse(statValues("count", "sum")).success).toBe(
			true
		)
		expect(panelFormSchema.safeParse(statValues("sum", "avg")).success).toBe(
			true
		)
		expect(panelFormSchema.safeParse(statValues("p95", "max")).success).toBe(
			true
		)
		expect(panelFormSchema.safeParse(statValues("avg", "last")).success).toBe(
			true
		)
	})
})

describe("rate and min interval", () => {
	test("a rate series round trips with its unit and minimum interval", () => {
		const panel = basePanel({
			event_name: "signup",
			aggregation: "rate",
			per: "1h",
			interval: "auto",
			min_interval: "1m",
		})
		const form = panelToForm(panel)
		expect(form.per).toBe("1h")
		expect(form.minInterval).toBe("1m")
		expect(formToPanelChanges(form).query).toEqual(panel.query)
	})

	test("per and min_interval are only saved when they apply", () => {
		const { query } = formToPanelChanges({
			...baseValues(),
			aggregation: "count",
			per: "1h",
			minInterval: "none",
		})
		expect(query.per).toBeUndefined()
		expect(query.min_interval).toBeUndefined()
	})

	test("a rate metric keeps its own unit, for tables and whole-range stats", () => {
		const table = basePanel({
			event_name: "signup",
			metrics: [
				{ key: "rpm", aggregation: "rate", per: "1m" },
				{ key: "total", aggregation: "count" },
			],
		})
		const tablePanel = { ...table, type: "table" as const }
		const changes = formToPanelChanges(panelToForm(tablePanel), table.query)
		expect(changes.query.metrics).toEqual(table.query.metrics)

		const stat = {
			...basePanel({
				event_name: "signup",
				metrics: [{ key: "value", aggregation: "rate", per: "1h" }],
			}),
			type: "stat" as const,
		}
		const form = panelToForm(stat)
		expect(form.per).toBe("1h")
		expect(formToPanelChanges(form, stat.query).query.metrics).toEqual(
			stat.query.metrics
		)
	})

	test("a minimum interval longer than a fixed interval is rejected", () => {
		const result = panelFormSchema.safeParse({
			...baseValues(),
			interval: "1m",
			minInterval: "5m",
		})
		expect(result.success).toBe(false)
		expect(
			panelFormSchema.safeParse({
				...baseValues(),
				interval: "auto",
				minInterval: "5m",
			}).success
		).toBe(true)
	})

	test("a rate stat cannot be summed but can be averaged", () => {
		const statValues = (reduce: PanelFormValues["reduce"]) => ({
			...baseValues(),
			type: "stat" as const,
			aggregation: "rate" as const,
			reduce,
		})
		expect(panelFormSchema.safeParse(statValues("sum")).success).toBe(false)
		expect(panelFormSchema.safeParse(statValues("avg")).success).toBe(true)
		expect(panelFormSchema.safeParse(statValues("last")).success).toBe(true)
	})
})

describe("metrics panels", () => {
	const metricPanel = (query: DataPanel["query"]) => basePanel(query)
	const metricValues = (): PanelFormValues => ({
		...baseValues(),
		source: "metrics",
		metric: "http_requests",
		eventName: "",
		aggregation: "rate",
		per: "1s",
	})

	test("round trips a metrics panel without event fields or the all-events filter", () => {
		const panel = metricPanel({
			source: "metrics",
			metric: "http_requests",
			aggregation: "rate",
			per: "1s",
			group_by: ["route"],
			filters: [{ property: "status", op: "eq", value: "500" }],
			interval: "auto",
			min_interval: "1m",
		})
		const form = panelToForm(panel)
		expect(form.source).toBe("metrics")
		expect(form.metric).toBe("http_requests")
		expect(form.eventName).toBe("")
		expect(formToPanelChanges(form, panel.query).query).toEqual(panel.query)
	})

	test("never writes an event name, a property or a cohort", () => {
		const changes = formToPanelChanges({
			...metricValues(),
			eventName: "signup",
			property: "amount",
			cohortEvent: "signup",
		})
		expect(changes.query).toEqual({
			source: "metrics",
			metric: "http_requests",
			aggregation: "rate",
			per: "1s",
			interval: "auto",
		})
	})

	test("table and pie metrics carry no property", () => {
		const column = {
			...newMetric("p95", []),
			property: "amount",
		}
		const table = formToPanelChanges({
			...metricValues(),
			type: "table",
			metrics: [column],
		})
		expect(table.query.metrics).toEqual([
			{ key: column.key, aggregation: "p95" },
		])
		const pie = formToPanelChanges({
			...metricValues(),
			type: "pie",
			aggregation: "sum",
			property: "amount",
			groupBy: ["route"],
		})
		expect(pie.query.metrics).toEqual([{ key: "value", aggregation: "sum" }])
	})

	test("leaving metrics for events drops the metric and restores the filter", () => {
		const existing = metricPanel({
			source: "metrics",
			metric: "http_requests",
			aggregation: "rate",
			per: "1s",
		}).query
		const changes = formToPanelChanges(
			{ ...baseValues(), eventName: "" },
			existing
		)
		expect(changes.query.source).toBe("events")
		expect(changes.query.metric).toBeUndefined()
		expect(changes.query.filters).toHaveLength(1)
	})

	test("needs a valid metric name and a metric aggregation", () => {
		const issues = (values: PanelFormValues) =>
			panelFormSchema
				.safeParse(values)
				.error?.issues.map((issue) => issue.path[0])
		expect(issues(metricValues())).toBeUndefined()
		expect(issues({ ...metricValues(), metric: "" })).toContain("metric")
		expect(issues({ ...metricValues(), metric: "1bad name" })).toContain(
			"metric"
		)
		expect(issues({ ...metricValues(), aggregation: "count" })).toContain(
			"aggregation"
		)
		expect(issues({ ...metricValues(), aggregation: "unique" })).toContain(
			"aggregation"
		)
	})

	test("ignores event-only checks", () => {
		const result = panelFormSchema.safeParse({
			...metricValues(),
			property: "bad key!",
			cohortFilters: [{ property: "event_name", op: "eq", value: "x" }],
		})
		expect(result.success).toBe(true)
	})

	test("table columns must use metric aggregations", () => {
		const result = panelFormSchema.safeParse({
			...metricValues(),
			type: "table",
			metrics: [newMetric("unique_actors", [])],
		})
		expect(result.error?.issues.map((issue) => issue.path[2])).toContain(
			"aggregation"
		)
	})
})

describe("switching the source", () => {
	test("resets event and metric specific fields", () => {
		const values = {
			...baseValues(),
			metrics: [newMetric("count", [])],
		}
		const toMetrics = switchSource(values, "metrics")
		expect(toMetrics).toMatchObject({
			source: "metrics",
			metric: "",
			eventName: "",
			aggregation: "rate",
			groupBy: [],
			filters: [],
			cohortEvent: "",
		})
		expect(toMetrics.metrics[0].aggregation).toBe("rate")
		expect(switchSource(values, "events").aggregation).toBe("count")
	})
})

describe("reconcileAggregations", () => {
	const fields = (aggregation: PanelFormValues["aggregation"]) => ({
		source: "metrics" as const,
		aggregation,
		metrics: [newMetric("p95", [])],
	})

	test("moves an aggregation the kind cannot do to the kind's default", () => {
		expect(reconcileAggregations(fields("rate"), "gauge")?.aggregation).toBe(
			"avg"
		)
		expect(reconcileAggregations(fields("p95"), "counter")?.aggregation).toBe(
			"rate"
		)
		expect(
			reconcileAggregations(fields("sum"), "gauge")?.metrics[0].aggregation
		).toBe("avg")
	})

	test("leaves a fitting form alone", () => {
		expect(
			reconcileAggregations(
				{ ...fields("p99"), metrics: [newMetric("avg", [])] },
				"histogram"
			)
		).toBeNull()
		expect(reconcileAggregations(fields("rate"), undefined)).toBeNull()
	})

	test("does nothing for events", () => {
		expect(
			reconcileAggregations({ ...fields("count"), source: "events" }, "gauge")
		).toBeNull()
	})
})

describe("actors panels", () => {
	const actorPanel = (
		query: DataPanel["query"],
		type: DataPanel["type"] = "timeseries"
	): DataPanel => ({
		...basePanel(query),
		type,
	})

	const cohortPanel: DataPanel = actorPanel(
		{
			source: "actors",
			actor_kind: "player",
			aggregation: "retention",
			stream: "backend",
			horizon_days: [7],
			acquisition_dimension: "channel",
			acquisition_value: { present: true, value: "ads" },
			interval: "1d",
		},
		"stat"
	)

	test("opens an existing actors panel with its actor fields", () => {
		const values = panelToForm(cohortPanel)
		expect(values.source).toBe("actors")
		expect(values.actorKind).toBe("player")
		expect(values.aggregation).toBe("retention")
		expect(values.stream).toBe("backend")
		expect(values.horizonDays).toBe("7")
		expect(values.acquisitionDimension).toBe("channel")
		expect(values.acquisitionGroup).toBe("value")
		expect(values.acquisitionValue).toBe("ads")
	})

	test("saving unchanged values keeps the actor fields and drops the event filter", () => {
		const changes = formToPanelChanges(
			panelToForm(cohortPanel),
			cohortPanel.query
		)
		expect(changes.query).toEqual({
			...cohortPanel.query,
		})
		expect(changes.query.filters).toBeUndefined()
	})

	test("reopening saved values gives the same form", () => {
		const first = panelToForm(cohortPanel)
		const saved: DataPanel = {
			...cohortPanel,
			...formToPanelChanges(first, cohortPanel.query),
		}
		expect(panelToForm(saved)).toEqual(first)
	})

	test("cancelling leaves the stored panel alone", () => {
		const edited = { ...panelToForm(cohortPanel), horizonDays: "30" }
		formToPanelChanges(edited, cohortPanel.query)
		expect(cohortPanel.query.horizon_days).toEqual([7])
	})

	test("saves an acquisition group with no value as an explicit present=false", () => {
		const values = {
			...panelToForm(cohortPanel),
			acquisitionGroup: "none" as const,
			acquisitionValue: "",
		}
		expect(
			formToPanelChanges(values, cohortPanel.query).query.acquisition_value
		).toEqual({ present: false })
	})

	test("requires a horizon for cohort measures and rejects one for others", () => {
		const missing = { ...panelToForm(cohortPanel), horizonDays: "" }
		expect(panelFormSchema.safeParse(missing).success).toBe(false)
		const daily = {
			...panelToForm(cohortPanel),
			aggregation: "dau" as const,
			horizonDays: "7",
		}
		const result = panelFormSchema.safeParse(daily)
		expect(result.success).toBe(false)
		expect(
			result.error?.issues.some((issue) => issue.path[0] === "horizonDays")
		).toBe(true)
	})

	test("rejects a horizon outside 1 to 365", () => {
		for (const horizonDays of ["0", "366", "2.5"]) {
			const values = { ...panelToForm(cohortPanel), horizonDays }
			expect(panelFormSchema.safeParse(values).success).toBe(false)
		}
	})

	test("rejects measures from two families in one table", () => {
		const values = {
			...panelToForm(cohortPanel),
			type: "table" as const,
			metrics: [newMetric("dau", []), newMetric("retention", ["dau"])],
		}
		const result = panelFormSchema.safeParse(values)
		expect(result.success).toBe(false)
	})

	test("rejects an event name, a cohort and a non-actor measure", () => {
		const values = panelToForm(cohortPanel)
		expect(
			panelFormSchema.safeParse({ ...values, eventName: "signup" }).success
		).toBe(false)
		expect(
			panelFormSchema.safeParse({ ...values, cohortEvent: "signup" }).success
		).toBe(false)
		expect(
			panelFormSchema.safeParse({ ...values, aggregation: "sum" }).success
		).toBe(false)
	})

	test("rejects an acquisition group without a dimension and actor series not daily", () => {
		const values = panelToForm(cohortPanel)
		expect(
			panelFormSchema.safeParse({ ...values, acquisitionDimension: "" }).success
		).toBe(false)
		expect(
			panelFormSchema.safeParse({ ...values, interval: "1h" }).success
		).toBe(false)
	})

	test("switching to events removes the actor-only fields", () => {
		const values = panelToForm(cohortPanel)
		const switched = {
			...values,
			...switchSource(values, "events"),
		}
		const changes = formToPanelChanges(switched, cohortPanel.query)
		expect(changes.query.stream).toBeUndefined()
		expect(changes.query.horizon_days).toBeUndefined()
		expect(changes.query.acquisition_dimension).toBeUndefined()
		expect(changes.query.acquisition_value).toBeUndefined()
		expect(changes.query.source).toBe("events")
	})

	test("switching to actors starts from the default measure", () => {
		const values = panelToForm(newPanelFromEvents())
		const switched = { ...values, ...switchSource(values, "actors") }
		expect(switched.aggregation).toBe("dau")
		expect(switched.stream).toBe("")
	})

	test("a daily measure drops the horizon when a cohort measure is replaced", () => {
		const values = {
			...panelToForm(cohortPanel),
			aggregation: "dau" as const,
			horizonDays: "",
		}
		const changes = formToPanelChanges(values, cohortPanel.query)
		expect(changes.query.horizon_days).toBeUndefined()
		expect(changes.query.acquisition_dimension).toBeUndefined()
	})
})

/** A blank events panel, the starting point of a switch to actors. */
function newPanelFromEvents(): DataPanel {
	return {
		...newPanel("timeseries", "signup"),
		grid: { x: 0, y: 0, w: 12, h: 8 },
	}
}
