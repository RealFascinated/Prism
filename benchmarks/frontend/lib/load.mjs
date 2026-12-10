import { mkdirSync, writeFileSync } from "node:fs"
import { HEAVY_DATA_PANELS, OUT_DIR } from "./config.mjs"
import { blockingTime, computeTti, summarizeNetwork } from "./analyze.mjs"
import { Tab, sleep } from "./browser.mjs"
import { summarizeCpuProfile } from "./profile.mjs"

export const TRACE_CATEGORIES = "-*,devtools.timeline,v8.execute,toplevel,blink.user_timing,disabled-by-default-devtools.timeline.frame,gpu,cc,viz,benchmark,loading"

/** Collects everything the page recorded about itself plus Chrome's counters. */
export async function collectPage(tab) {
	return tab.page.evaluate(() => {
		const bench = window.__bench
		const navigation = performance.getEntriesByType("navigation")[0]
		const copy = JSON.parse(JSON.stringify({ ...bench, startFrames: undefined, stopFrames: undefined, frames: undefined }))
		return {
			...copy,
			navigation: navigation && navigation.toJSON(),
			now: performance.now(),
			panels: [...document.querySelectorAll("div.tabular-nums")].map((footer) => {
				let node = footer
				for (let depth = 0; depth < 6 && node; depth++) {
					node = node.parentElement
					const title = node?.querySelector("h2, h3, [data-slot=card-title], [data-slot=panel-title]")
					if (title) {
						return { title: title.textContent.trim(), footer: footer.textContent.trim() }
					}
				}
				return { title: "?", footer: footer.textContent.trim() }
			}),
			canvases: document.querySelectorAll("canvas").length,
		}
	})
}

/**
 * One page load with full instrumentation. `context` decides cold (fresh context) or warm (context that already
 * loaded the page). Returns flat numbers plus the raw network summary.
 */
export async function loadOnce(context, profile, path, options = {}) {
	const { cookieJar, tracePath, cpuProfile, coverage, react, expectFooters = 0, screenshot, tailMs = 5600, label } = options
	const tab = await Tab.open(context, profile, { cookieJar, react })
	const heapSamples = []
	const sampler = setInterval(() => {
		tab.metrics().then((metrics) => heapSamples.push(metrics.JSHeapUsedSize)).catch(() => {})
	}, 400)
	if (tracePath) {
		await tab.page.tracing.start({ path: tracePath, categories: TRACE_CATEGORIES.split(",") })
	}
	if (coverage) {
		await tab.page.coverage.startJSCoverage({ resetOnNavigation: false })
		await tab.page.coverage.startCSSCoverage({ resetOnNavigation: false })
	}
	if (cpuProfile) {
		await tab.cdp.send("Profiler.enable")
		await tab.cdp.send("Profiler.setSamplingInterval", { interval: 250 })
		await tab.cdp.send("Profiler.start")
	}
	const startedAt = Date.now()
	await tab.goto(path, { waitFor: "load" })
	const loadedAt = Date.now() - startedAt
	await tab.settle({ expectFooters, quietMs: profile.network ? 1500 : 800 })
	await sleep(tailMs)
	const observedUntil = (await tab.page.evaluate(() => performance.now())) - 0
	const page = await collectPage(tab)
	const metricsBefore = await tab.metrics()
	const metricsAfter = await tab.gcMetrics()
	const result = { label, path, profile: profile.name, wallLoadEventMs: loadedAt }

	let profileSummary
	if (cpuProfile) {
		const { profile: raw } = await tab.cdp.send("Profiler.stop")
		profileSummary = await summarizeCpuProfile(raw, options.assetsDirectory)
	}
	let coverageSummary
	if (coverage) {
		const js = await tab.page.coverage.stopJSCoverage()
		const css = await tab.page.coverage.stopCSSCoverage()
		const sum = (entries) =>
			entries.map((entry) => {
				const used = entry.ranges.reduce((total, range) => total + range.end - range.start, 0)
				return { url: entry.url.replace(/^https?:\/\/[^/]+/, ""), total: entry.text.length, used, unusedPct: Math.round((1 - used / Math.max(1, entry.text.length)) * 1000) / 10 }
			}).filter((entry) => entry.total > 0)
		const jsRows = sum(js).filter((entry) => entry.url.endsWith(".js"))
		const cssRows = sum(css)
		coverageSummary = {
			jsTotal: jsRows.reduce((total, row) => total + row.total, 0),
			jsUsed: jsRows.reduce((total, row) => total + row.used, 0),
			cssTotal: cssRows.reduce((total, row) => total + row.total, 0),
			cssUsed: cssRows.reduce((total, row) => total + row.used, 0),
			js: jsRows.sort((a, b) => b.total - a.total).slice(0, 25),
			css: cssRows,
		}
	}
	if (tracePath) {
		await tab.page.tracing.stop()
	}
	if (screenshot) {
		mkdirSync(`${OUT_DIR}/screenshots`, { recursive: true })
		await tab.page.screenshot({ path: `${OUT_DIR}/screenshots/${screenshot}.png`, fullPage: false })
	}
	clearInterval(sampler)

	const documentRequest = [...tab.recorder.requests.values()].find((request) => request.type === "Document")
	const origin = documentRequest?.start ?? 0
	const network = summarizeNetwork(tab.recorder.requests, origin)
	const fcp = page.paints["first-contentful-paint"] ?? null
	const lcpEntry = page.lcp.at(-1)
	const tti = computeTti({ fcp, longTasks: page.longTasks, requests: network.resources.map((row) => ({ startMs: row.startMs, endMs: row.endMs })), observedUntil: page.now })
	const tbtEnd = tti ?? page.now
	const longTasks = page.longTasks
	const footerTimes = page.footerTimeline
	const allPanels = expectFooters ? footerTimes.find(([, count]) => count >= expectFooters)?.[0] ?? null : null
	const firstPanel = footerTimes[0]?.[0] ?? null
	const navigation = page.navigation ?? {}
	Object.assign(result, {
		ttfbMs: navigation.responseStart ?? null,
		domInteractiveMs: navigation.domInteractive ?? null,
		domContentLoadedMs: navigation.domContentLoadedEventEnd ?? null,
		loadEventMs: navigation.loadEventEnd ?? null,
		fcpMs: fcp,
		lcpMs: lcpEntry?.time ?? null,
		lcpElement: lcpEntry ? `${lcpEntry.tag}` : null,
		cls: page.cls,
		ttiMs: tti,
		tbtMs: fcp != null ? blockingTime(longTasks, fcp, tbtEnd) : null,
		tbtAllMs: blockingTime(longTasks, 0, page.now),
		longTaskCount: longTasks.length,
		longTaskTotalMs: longTasks.reduce((total, task) => total + task.duration, 0),
		longTaskMaxMs: Math.max(0, ...longTasks.map((task) => task.duration)),
		panelsInHtmlMs: allPanels ?? firstPanel,
		chartsMountedMs: page.canvasTimeline.at(-1)?.[0] ?? null,
		lastRenderActivityMs: page.lastActivity,
		canvasCount: page.canvases,
		requests: network.total.requests,
		transferredBytes: network.total.transferred,
		decodedBytes: network.total.decoded,
		jsTransferred: network.byKind.script?.transferred ?? 0,
		jsDecoded: network.byKind.script?.decoded ?? 0,
		cssTransferred: network.byKind.stylesheet?.transferred ?? 0,
		fontTransferred: network.byKind.font?.transferred ?? 0,
		imageTransferred: network.byKind.image?.transferred ?? 0,
		apiTransferred: network.api.transferred,
		apiRequests: network.api.count,
		apiQueryRequests: network.api.queryCount,
		apiMedianMs: network.api.durationMsMedian,
		apiP95Ms: network.api.durationMsP95,
		apiMaxMs: network.api.durationMsMax,
		apiDuplicates: network.api.duplicates.reduce((total, entry) => total + entry.count - 1, 0),
		apiWaves: network.api.waves,
		criticalPathLength: network.criticalPath.length,
		criticalPathEndMs: network.criticalPath.endMs,
		lastResponseEndMs: network.lastResponseEndMs,
		heapUsedAfterGcMB: metricsAfter.JSHeapUsedSize / 1e6,
		heapPeakMB: Math.max(metricsBefore.JSHeapUsedSize, ...heapSamples) / 1e6,
		heapTotalMB: metricsAfter.JSHeapTotalSize / 1e6,
		domNodes: metricsAfter.Nodes,
		jsEventListeners: metricsAfter.JSEventListeners,
		layoutCount: metricsAfter.LayoutCount,
		recalcStyleCount: metricsAfter.RecalcStyleCount,
		scriptMs: metricsAfter.ScriptDuration * 1000,
		layoutMs: metricsAfter.LayoutDuration * 1000,
		recalcStyleMs: metricsAfter.RecalcStyleDuration * 1000,
		taskMs: metricsAfter.TaskDuration * 1000,
		canvasClears: page.canvasClears,
		resizeObserverCallbacks: page.resizeCallbacks,
		reactCommits: page.reactCommits,
	})
	const detail = { network, page: { clsEntries: page.clsEntries, lcp: page.lcp, longTasks, footerTimeline: footerTimes, canvasTimeline: page.canvasTimeline, panels: page.panels, renders: page.renders }, profile: profileSummary, coverage: coverageSummary }
	await tab.close()
	return { result, detail }
}

export function saveJson(relativePath, data) {
	const full = `${OUT_DIR}/${relativePath}`
	mkdirSync(full.slice(0, full.lastIndexOf("/")), { recursive: true })
	writeFileSync(full, JSON.stringify(data, null, 1))
}

export { HEAVY_DATA_PANELS }
