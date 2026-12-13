/**
 * Extends the bench seed (benchmarks/scripts/seed.sh) for the frontend benchmark: 30 days of hourly metrics
 * (16 hosts, counters, gauges, histograms) in bench-large, a 47-panel dashboard over 30 days with every panel type,
 * a copy that refreshes every 10 s, and a few small dashboards for the list page.
 * Usage: BENCH_DIR=... bun seed-dashboards.ts
 */
import { ApiClient } from "../seed/api-client.ts"
import { readSeedFile } from "../seed/seed-file.ts"
import dashboardDefinitionSchema from "../../backend/src/main/resources/dashboard/definition.schema.json" with { type: "json" }

const seed = readSeedFile()
if (!seed) {
	throw new Error("run benchmarks/scripts/seed.sh first")
}
const projectId = seed.projects.large.id
const api = new ApiClient()
await api.json("GET", "/api/v1/setup/status")
await api.json("POST", "/api/v1/auth/login", seed.admin)

const hosts = Array.from({ length: 16 }, (_, index) => `host-${String(index + 1).padStart(2, "0")}`)
const routes = ["/api/events", "/api/login", "/api/query", "/api/dashboards", "/api/metrics", "/healthz"]
const queues = Array.from({ length: 12 }, (_, index) => `queue-${index + 1}`)
const nowMs = Date.now()
const hourMs = 3_600_000

async function ingestMetrics(): Promise<void> {
	let sent = 0
	for (let day = 0; day < 30; day++) {
		const metrics: unknown[] = []
		for (let hour = 0; hour < 24; hour++) {
			const end = nowMs - (day * 24 + hour) * hourMs
			const window = { start: end - hourMs, end }
			hosts.forEach((host, hostIndex) => {
				const wave = Math.sin((end / hourMs + hostIndex * 3) / 5)
				for (const status of ["200", "500"]) {
					for (const route of routes.slice(0, 3)) {
						metrics.push({
							name: "http_requests_total",
							kind: "counter",
							labels: { host, route, status },
							...window,
							value: status === "200" ? Math.round(800 + 300 * wave + hostIndex * 20) : Math.round(3 + 2 * wave + (hostIndex % 4)),
						})
					}
				}
				metrics.push({ name: "cpu_usage", kind: "gauge", labels: { host }, ...window, value: Math.round(40 + 25 * wave + hostIndex) })
			})
			queues.forEach((queue, queueIndex) => {
				metrics.push({ name: "queue_depth", kind: "gauge", labels: { queue }, ...window, value: Math.round(30 + 20 * Math.cos((end / hourMs + queueIndex) / 4) + queueIndex) })
			})
			routes.forEach((route, routeIndex) => {
				metrics.push({
					name: "request_duration_ms",
					kind: "histogram",
					labels: { route },
					...window,
					histogram: { count: 100, sum: 4200 + routeIndex * 300, min: 8, max: 190, zero: 0, buckets: { "105": 40 - routeIndex, "120": 35, "140": 20, "160": 5 + routeIndex } },
				})
			})
		}
		for (let offset = 0; offset < metrics.length; offset += 500) {
			const response = await fetch(`${seed!.apiUrl}/api/v1/ingest`, {
				method: "POST",
				headers: { authorization: `Bearer ${seed!.projects.large.secretKey}`, "content-type": "application/json" },
				body: JSON.stringify({ batch_id: crypto.randomUUID(), sent_at: new Date().toISOString(), metrics: metrics.slice(offset, offset + 500) }),
			})
			if (!response.ok) {
				throw new Error(`metrics ingest ${response.status}: ${(await response.text()).slice(0, 300)}`)
			}
			sent += Math.min(500, metrics.length - offset)
		}
	}
	console.log(`ingested ${sent} metric points`)
}

type Panel = Record<string, unknown>
let cursorY = 0
let panelCounter = 0
const panels: Panel[] = []

function row(title: string): void {
	panels.push({ id: `row_${panelCounter++}`, title, type: "row", collapsed: false, grid: { x: 0, y: cursorY, w: 24, h: 1 } })
	cursorY += 1
}

/** Places panels of the same height left to right, wrapping when a row of the grid is full. */
function place(items: Array<{ title: string; type: string; w: number; h: number; query: unknown; display?: unknown }>): void {
	let x = 0
	let rowHeight = 0
	for (const item of items) {
		if (x + item.w > 24) {
			cursorY += rowHeight
			x = 0
			rowHeight = 0
		}
		panels.push({ id: `p${panelCounter++}`, title: item.title, type: item.type, grid: { x, y: cursorY, w: item.w, h: item.h }, query: item.query, ...(item.display ? { display: item.display } : {}) })
		x += item.w
		rowHeight = Math.max(rowHeight, item.h)
	}
	cursorY += rowHeight
}

const names = ["page_view", "button_click", "api_request", "purchase", "login", "search", "api_error", "checkout_complete"]
const stat = (title: string, query: unknown, reduce = "sum", format = "number") => ({ title, type: "stat", w: 3, h: 4, query, display: { reduce, format } })
const series = (title: string, query: unknown) => ({ title, type: "timeseries", w: 12, h: 8, query })

row("Overview")
place(names.map((name) => stat(`${name} total`, { event_name: name, aggregation: "count", interval: "auto" })))
row("Traffic")
place([
	series("Page views by version", { event_name: "page_view", aggregation: "count", group_by: ["version"], interval: "auto" }),
	series("API requests by region", { event_name: "api_request", aggregation: "count", group_by: ["region"], interval: "auto" }),
	series("Avg API duration by version", { event_name: "api_request", aggregation: "avg", property: "duration_ms", group_by: ["version"], interval: "auto" }),
	series("p95 API duration by region", { event_name: "api_request", aggregation: "p95", property: "duration_ms", group_by: ["region"], interval: "auto" }),
	series("Button clicks by platform", { event_name: "button_click", aggregation: "count", group_by: ["platform"], interval: "auto" }),
	series("Errors by country", { event_name: "api_error", aggregation: "count", group_by: ["country"], interval: "auto" }),
])
row("Breakdowns")
place([
	...["region", "platform", "env", "version"].map((property) => ({ title: `Purchases by ${property}`, type: "bar", w: 6, h: 8, query: { event_name: "purchase", aggregation: "count", group_by: [property], interval: "1d" } })),
	...["region", "platform", "country", "version"].map((property) => ({ title: `Logins by ${property}`, type: "bar", w: 6, h: 8, query: { event_name: "login", aggregation: "count", group_by: [property], interval: "1d" } })),
	...["country", "version", "platform", "region", "env", "country"].map((property, index) => ({
		title: `Share of ${names[index]} by ${property}`,
		type: "pie",
		w: 4,
		h: 8,
		query: { event_name: names[index], group_by: [property], metrics: [{ key: "events", aggregation: "count" }] },
	})),
])
row("Tables")
place(["region", "country", "version", "platform", "server_id"].map((property) => ({
	title: `Top ${property}`,
	type: "table",
	w: 12,
	h: 8,
	query: { event_name: "api_request", group_by: [property], metrics: [{ key: "requests", aggregation: "count" }, { key: "avg_ms", aggregation: "avg", property: "duration_ms" }, { key: "p95_ms", aggregation: "p95", property: "duration_ms" }], limit: 20 },
})))
row("Metrics")
const metricSeries = (title: string, query: unknown) => ({ title, type: "timeseries", w: 8, h: 8, query: { source: "metrics", interval: "auto", ...(query as object) } })
place([
	metricSeries("Request rate by host", { metric: "http_requests_total", aggregation: "rate", per: "1m", group_by: ["host"] }),
	metricSeries("CPU by host", { metric: "cpu_usage", aggregation: "avg", group_by: ["host"] }),
	metricSeries("Queue depth", { metric: "queue_depth", aggregation: "max", group_by: ["queue"] }),
	metricSeries("p95 latency by route", { metric: "request_duration_ms", aggregation: "p95", group_by: ["route"] }),
	metricSeries("p99 latency by route", { metric: "request_duration_ms", aggregation: "p99", group_by: ["route"] }),
	metricSeries("Requests by status", { metric: "http_requests_total", aggregation: "sum", group_by: ["status"] }),
	{ title: "Avg CPU", type: "stat", w: 6, h: 4, query: { source: "metrics", metric: "cpu_usage", aggregation: "avg", interval: "auto" }, display: { reduce: "last", format: "percent" } },
	{ title: "Peak queue", type: "stat", w: 6, h: 4, query: { source: "metrics", metric: "queue_depth", aggregation: "max", interval: "auto" }, display: { reduce: "max" } },
	{ title: "Requests by route", type: "bar", w: 12, h: 4, query: { source: "metrics", metric: "http_requests_total", aggregation: "sum", group_by: ["route"], interval: "1d" } },
])

function definition(refresh: string, items: Panel[] = panels): unknown {
	return { schema_version: dashboardDefinitionSchema.properties.schema_version.const, time: { from: "now-30d", to: "now" }, refresh, variables: [], shared_crosshair: false, panels: items }
}

async function createDashboard(name: string, body: unknown): Promise<string> {
	const created = await api.json<{ id: string }>("POST", `/api/v1/projects/${projectId}/dashboards`, { name, definition: body })
	console.log(`dashboard ${name}: ${created.id}`)
	return created.id
}

if (!process.env.SKIP_METRICS) {
	await ingestMetrics()
}
const heavyId = await createDashboard("Heavy", definition("off"))
const refreshId = await createDashboard("Heavy refresh 10s", definition("10s"))
const small: Panel[] = [
	{ id: "a", title: "Page views", type: "timeseries", grid: { x: 0, y: 0, w: 24, h: 8 }, query: { event_name: "page_view", aggregation: "count", interval: "auto" } },
	{ id: "b", title: "Total", type: "stat", grid: { x: 0, y: 8, w: 8, h: 4 }, query: { event_name: "page_view", aggregation: "count", interval: "auto" } },
]
for (let index = 1; index <= 8; index++) {
	await createDashboard(`Small ${index}`, { ...(definition("off", small) as object), time: { from: "now-24h", to: "now" } })
}
console.log(JSON.stringify({ projectId, orgId: seed.orgId, heavyId, refreshId, panelCount: panels.length }))
