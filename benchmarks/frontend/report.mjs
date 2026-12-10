/**
 * Turns the raw summaries in the output dir into the markdown tables used by RESULTS.md (written to tables.md).
 * Usage: node report.mjs
 */
import { existsSync, readdirSync, readFileSync, writeFileSync } from "node:fs"
import { OUT_DIR } from "./lib/config.mjs"

const read = (path) => (existsSync(`${OUT_DIR}/${path}`) ? JSON.parse(readFileSync(`${OUT_DIR}/${path}`, "utf8")) : null)
const cell = (summary, scale = 1, digits = 0) => {
	if (!summary) return "n/a"
	const format = (value) => (value / scale).toFixed(digits)
	return summary.min === summary.max ? format(summary.median) : `${format(summary.median)} (${format(summary.min)}–${format(summary.max)})`
}
const out = []
const table = (headers, rows) => {
	out.push(`| ${headers.join(" | ")} |`, `|${headers.map(() => "---").join("|")}|`, ...rows.map((row) => `| ${row.join(" | ")} |`), "")
}

const loadColumns = [
	["TTFB ms", "ttfbMs", 1, 0],
	["FCP ms", "fcpMs", 1, 0],
	["LCP ms", "lcpMs", 1, 0],
	["Charts mounted ms", "chartsMountedMs", 1, 0],
	["TBT ms", "tbtMs", 1, 0],
	["TTI ms", "ttiMs", 1, 0],
	["CLS", "cls", 1, 3],
	["Long tasks", "longTaskCount", 1, 0],
	["Longest task ms", "longTaskMaxMs", 1, 0],
	["Requests", "requests", 1, 0],
	["Transferred KB", "transferredBytes", 1000, 0],
	["JS KB (wire / decoded)", null],
	["Heap after GC MB", "heapUsedAfterGcMB", 1, 0],
	["Heap peak MB", "heapPeakMB", 1, 0],
	["DOM nodes", "domNodes", 1, 0],
	["Listeners", "jsEventListeners", 1, 0],
	["Script ms", "scriptMs", 1, 0],
	["Layout+style ms", null],
]
for (const profile of ["desktop", "mobile", "slow"]) {
	const data = read(`summary/load-${profile}.json`)
	if (!data) continue
	out.push(`### Page loads, ${profile} profile (${data.runs} runs, median and min–max)`, "")
	for (const kind of ["cold", "warm"]) {
		const headers = ["Page", ...loadColumns.map(([name]) => name)]
		const rows = Object.entries(data.summary).map(([page, entry]) => {
			const run = entry[kind]
			return [
				page,
				...loadColumns.map(([, key, scale, digits]) => {
					if (key) return cell(run[key], scale, digits)
					if (loadColumns.find(([, k]) => k === key) && false) return ""
					return ""
				}),
			]
		})
		// Composite columns
		rows.forEach((row, index) => {
			const run = Object.values(data.summary)[index][kind]
			row[1 + loadColumns.findIndex(([name]) => name.startsWith("JS KB"))] = `${cell(run.jsTransferred, 1000)} / ${cell(run.jsDecoded, 1000)}`
			row[1 + loadColumns.findIndex(([name]) => name.startsWith("Layout"))] = cell({ median: (run.layoutMs?.median ?? 0) + (run.recalcStyleMs?.median ?? 0), min: 0, max: 0 }, 1, 0)
		})
		out.push(`**${kind}**`, "")
		table(headers, rows)
	}
}

const interactColumns = [
	["Settle ms", "settleMs", 0],
	["FPS", "fps", 1],
	["Frame p95 ms", "frameMsP95", 0],
	["Dropped %", "droppedFramePct", 0],
	["Long tasks", "longTaskCount", 0],
	["Longest ms", "longTaskMaxMs", 0],
	["Blocking ms", "blockingMs", 0],
	["Input delay max ms", "inputDelayMaxMs", 0],
	["Renderer CPU %", "cpuRendererPct", 0],
	["GPU CPU %", "cpuGpuPct", 0],
	["Canvas redraws", "canvasRedraws", 0],
	["API reqs", "apiRequests", 0],
	["Script ms", "scriptMs", 0],
	["Layout ms", "layoutMs", 0],
]
for (const profile of ["desktop", "mobile", "slow"]) {
	const data = read(`summary/interact-${profile}-software.json`)
	if (!data) continue
	out.push(`### Interactions, ${profile} profile (${data.runs} runs)`, "")
	table(["Step", ...interactColumns.map(([name]) => name)], Object.entries(data.summary).map(([name, entry]) => [name, ...interactColumns.map(([, key, digits]) => (entry.skipped || entry.error ? entry.skipped ?? "error" : cell(entry[key], 1, digits)))]))
}
for (const file of existsSync(`${OUT_DIR}/summary`) ? readdirSync(`${OUT_DIR}/summary`).filter((name) => /^interact-.*-hardware/.test(name)) : []) {
	const data = read(`summary/${file}`)
	out.push(`### Interactions with hardware GPU (${file})`, "")
	table(["Step", ...interactColumns.map(([name]) => name)], Object.entries(data.summary).map(([name, entry]) => [name, ...interactColumns.map(([, key, digits]) => cell(entry[key], 1, digits))]))
}

const lighthouse = read("lighthouse/summary.json")
if (lighthouse) {
	out.push("### Lighthouse (performance category)", "")
	const ids = [["Score", "score", 1, 0], ["FCP ms", "first-contentful-paint", 1, 0], ["LCP ms", "largest-contentful-paint", 1, 0], ["TBT ms", "total-blocking-time", 1, 0], ["CLS", "cumulative-layout-shift", 1, 3], ["Speed Index ms", "speed-index", 1, 0], ["TTI ms", "interactive", 1, 0], ["Server response ms", "server-response-time", 1, 0], ["Total bytes KB", "total-byte-weight", 1000, 0], ["Unused JS KB (est. savings)", "unused-javascript", 1, 0]]
	table(["Page / preset", ...ids.map(([name]) => name)], Object.entries(lighthouse).map(([key, entry]) => [key, ...ids.map(([, id, scale, digits]) => cell(entry[id], scale, digits))]))
}
writeFileSync(`${OUT_DIR}/tables.md`, out.join("\n"))
console.log(`wrote ${OUT_DIR}/tables.md (${out.length} lines)`)
