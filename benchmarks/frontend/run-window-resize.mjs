/**
 * Drags the window width on the Heavy dashboard (default 1440 -> 900 -> 1440 in 60 steps over about 2 s, no pauses) and
 * measures the main thread while the window changes and until every visible chart is repainted at its final size.
 * Usage: BENCH_BASE_URL=https://127.0.0.1:4443 node run-window-resize.mjs [--throttle 1] [--runs 3] [--steps 60]
 *        [--cpu-profile <assets directory of a --sourcemap build>] [--out result.json]
 * Reports per run: main-thread busy ms (Chrome TaskDuration), script/layout/style ms, long tasks, the longest long task,
 * and the time from the last width change until all charts in the viewport match their container.
 */
import { writeFileSync } from "node:fs"
import { parseArgs } from "node:util"
import { PATHS, PROFILES } from "./lib/config.mjs"
import { Tab, launchBrowser, sessionCookies, sleep } from "./lib/browser.mjs"
import { waitRenderQuiet } from "./lib/interact.mjs"
import { summarizeCpuProfile } from "./lib/profile.mjs"

const { values } = parseArgs({
	options: {
		throttle: { type: "string", default: "1" },
		runs: { type: "string", default: "3" },
		steps: { type: "string", default: "60" },
		"cpu-profile": { type: "string" },
		out: { type: "string" },
	},
})
const throttle = Number(values.throttle)
const stepCount = Number(values.steps)
const profile = { ...PROFILES.desktop, cpu: throttle }
const widthLow = 900
const widthHigh = 1440
const stepIntervalMs = 33

const median = (numbers) => [...numbers].sort((first, second) => first - second)[Math.floor(numbers.length / 2)]

/** Widths of one drag: down to the low width and back, evenly spaced. */
function dragWidths() {
	const widths = []
	for (let step = 1; step <= stepCount; step++) {
		const progress = step / stepCount
		const triangle = progress < 0.5 ? progress * 2 : (1 - progress) * 2
		widths.push(Math.round(widthHigh - (widthHigh - widthLow) * triangle))
	}
	return widths
}

/** Runs in the page: how many charts intersect the viewport and how many of them are drawn at their container's size. */
function chartState() {
	const roots = [...document.querySelectorAll("[_echarts_instance_]")]
	let visible = 0
	let matching = 0
	for (const root of roots) {
		const box = root.getBoundingClientRect()
		if (box.bottom < 0 || box.top > innerHeight || box.width === 0) {
			continue
		}
		visible++
		const canvas = root.querySelector("canvas")
		if (canvas && Math.abs(parseFloat(canvas.style.width) - root.clientWidth) <= 1 && Math.abs(parseFloat(canvas.style.height) - root.clientHeight) <= 1) {
			matching++
		}
	}
	return { visible, matching, now: performance.now() }
}

const cookieJar = await sessionCookies()
const browser = await launchBrowser()
const results = []
for (let run = 1; run <= Number(values.runs); run++) {
	const context = await browser.createBrowserContext()
	const tab = await Tab.open(context, { ...profile, cpu: 1 }, { cookieJar })
	await tab.goto(PATHS.dashboard)
	await tab.settle({ quietMs: 1500 })
	await tab.page.evaluate(() => {
		window.__resize = { longTasks: [] }
		new PerformanceObserver((list) => list.getEntries().forEach((entry) => window.__resize.longTasks.push({ start: entry.startTime, duration: entry.duration }))).observe({ type: "longtask", buffered: false })
	})
	const baseline = await tab.page.evaluate(chartState)
	if (throttle > 1) {
		await tab.cdp.send("Emulation.setCPUThrottlingRate", { rate: throttle })
	}
	const profiling = Boolean(values["cpu-profile"])
	if (profiling) {
		await tab.cdp.send("Profiler.enable")
		await tab.cdp.send("Profiler.setSamplingInterval", { interval: 250 })
		await tab.cdp.send("Profiler.start")
	}
	const before = await tab.metrics()
	const startTime = await tab.page.evaluate(() => performance.now())
	let lastStepTime = startTime
	for (const width of dragWidths()) {
		const stepStarted = Date.now()
		await tab.cdp.send("Emulation.setDeviceMetricsOverride", { width, height: PROFILES.desktop.height, deviceScaleFactor: 1, mobile: false })
		const remaining = stepIntervalMs - (Date.now() - stepStarted)
		if (remaining > 0) {
			await sleep(remaining)
		}
	}
	lastStepTime = await tab.page.evaluate(() => performance.now())
	const dragMs = lastStepTime - startTime
	let repaintedAt = null
	for (let attempt = 0; attempt < 400; attempt++) {
		const state = await tab.page.evaluate(chartState)
		if (state.visible > 0 && state.matching === state.visible) {
			repaintedAt = state.now
			break
		}
		await sleep(20)
	}
	await waitRenderQuiet(tab, 400)
	const after = await tab.metrics()
	let cpuSummary
	if (profiling) {
		const { profile: cpuProfile } = await tab.cdp.send("Profiler.stop")
		cpuSummary = await summarizeCpuProfile(cpuProfile, values["cpu-profile"], { topFunctions: 40 })
	}
	const endTime = await tab.page.evaluate(() => performance.now())
	const longTasks = (await tab.page.evaluate(() => window.__resize.longTasks)).filter((task) => task.start >= startTime - 1)
	const delta = (name) => Math.round((after[name] - before[name]) * 1000)
	const final = await tab.page.evaluate(chartState)
	results.push({
		run,
		visibleCharts: final.visible,
		baselineVisibleCharts: baseline.visible,
		dragMs: Math.round(dragMs),
		busyMs: delta("TaskDuration"),
		scriptMs: delta("ScriptDuration"),
		layoutMs: delta("LayoutDuration"),
		styleMs: delta("RecalcStyleDuration"),
		layoutCount: after.LayoutCount - before.LayoutCount,
		longTaskCount: longTasks.length,
		longTaskTotalMs: Math.round(longTasks.reduce((sum, task) => sum + task.duration, 0)),
		longTaskMaxMs: Math.round(Math.max(0, ...longTasks.map((task) => task.duration))),
		repaintedAfterDragMs: repaintedAt === null ? null : Math.round(repaintedAt - lastStepTime),
		totalMs: Math.round(endTime - startTime),
		cpuSummary,
	})
	console.log(JSON.stringify({ ...results.at(-1), cpuSummary: undefined }))
	if (cpuSummary) {
		console.log(JSON.stringify(cpuSummary.byFunction.slice(0, 40), null, 1))
		console.log(JSON.stringify(cpuSummary.byPackageOrFile.slice(0, 15)))
	}
	await tab.close()
	await context.close()
}
await browser.close()
const keys = ["busyMs", "scriptMs", "layoutMs", "styleMs", "longTaskCount", "longTaskTotalMs", "longTaskMaxMs", "repaintedAfterDragMs", "totalMs"]
const summary = Object.fromEntries(keys.map((key) => [key, median(results.map((result) => result[key] ?? 0))]))
console.log(`MEDIAN throttle=${throttle}x ${JSON.stringify(summary)}`)
if (values.out) {
	writeFileSync(values.out, JSON.stringify({ throttle, results, summary }, null, 1))
}
