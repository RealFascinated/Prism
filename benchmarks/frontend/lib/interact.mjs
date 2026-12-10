import { mkdirSync } from "node:fs"
import { OUT_DIR } from "./config.mjs"
import { analyzeTrace, frameStats, summarizeNetwork } from "./analyze.mjs"
import { sleep } from "./browser.mjs"
import { TRACE_CATEGORIES } from "./load.mjs"
import { percentile } from "./stats.mjs"

/** Sum of CPU seconds of browser, GPU and renderer processes (Chrome's own accounting). */
export async function processCpu(browserCdp) {
	const { processInfo } = await browserCdp.send("SystemInfo.getProcessInfo")
	const result = { browser: 0, renderer: 0, gpu: 0, other: 0 }
	for (const info of processInfo) {
		const key = info.type === "browser" ? "browser" : info.type === "renderer" ? "renderer" : info.type === "GPU" ? "gpu" : "other"
		result[key] += info.cpuTime
	}
	return result
}

export async function clickByText(tab, selector, text, { exact = true } = {}) {
	const handle = await tab.page.evaluateHandle(
		(selectorValue, textValue, exactValue) =>
			[...document.querySelectorAll(selectorValue)].find((element) => {
				const content = element.textContent.trim()
				return exactValue ? content === textValue : content.includes(textValue)
			}) ?? null,
		selector,
		text,
		exact
	)
	const element = handle.asElement()
	if (!element) {
		throw new Error(`no element ${selector} with text "${text}"`)
	}
	await element.scrollIntoView()
	await element.click()
}

export async function clickSelector(tab, selector) {
	const element = await tab.page.$(selector)
	if (!element) {
		throw new Error(`no element ${selector}`)
	}
	await element.click()
}

/** Waits until nothing was drawn or mutated for `quietMs` (no network condition), returns the last activity time. */
export async function waitRenderQuiet(tab, quietMs = 300, timeoutMs = 60000) {
	const deadline = Date.now() + timeoutMs
	for (;;) {
		const { now, last } = await tab.page.evaluate(() => ({ now: performance.now(), last: window.__bench.lastActivity }))
		if (now - last > quietMs) {
			return last
		}
		if (Date.now() > deadline) {
			return last
		}
		await sleep(80)
	}
}

/**
 * Runs `action` and reports how long the page took to settle, plus long tasks, input latency, frames, requests,
 * CPU and main thread counters while it ran. `withNetwork` also waits for requests the action started.
 */
export async function measureAction(tab, browserCdp, name, action, { withNetwork = false, tracePath, quietMs = 400, activeFrames = true } = {}) {
	await waitRenderQuiet(tab)
	const before = {
		metrics: await tab.metrics(),
		cpu: await processCpu(browserCdp),
		wall: Date.now(),
		bench: await tab.page.evaluate(() => ({ longTasks: window.__bench.longTasks.length, events: window.__bench.events.length, canvasClears: window.__bench.canvasClears, resizeCallbacks: window.__bench.resizeCallbacks, resizeMs: window.__bench.resizeMs, reactCommits: window.__bench.reactCommits, now: performance.now() })),
		requestKeys: new Set(tab.recorder.requests.keys()),
	}
	if (tracePath) {
		await tab.page.tracing.start({ path: tracePath, categories: TRACE_CATEGORIES.split(",") })
	}
	await tab.page.evaluate(() => window.__bench.startFrames())
	const startedWall = Date.now()
	const actionResult = await action()
	const actionMs = Date.now() - startedWall
	if (withNetwork) {
		await sleep(150)
		const deadline = Date.now() + 120000
		while ((tab.recorder.inflight > 0 || Date.now() - tab.recorder.lastEvent < 500) && Date.now() < deadline) {
			await sleep(100)
		}
	}
	const lastActivity = await waitRenderQuiet(tab, quietMs)
	const frames = await tab.page.evaluate(() => window.__bench.stopFrames())
	const endWall = Date.now()
	if (tracePath) {
		await tab.page.tracing.stop()
	}
	const after = {
		metrics: await tab.metrics(),
		cpu: await processCpu(browserCdp),
		bench: await tab.page.evaluate(() => ({ longTasks: window.__bench.longTasks.slice(), events: window.__bench.events.slice(), canvasClears: window.__bench.canvasClears, resizeCallbacks: window.__bench.resizeCallbacks, resizeMs: window.__bench.resizeMs, reactCommits: window.__bench.reactCommits, now: performance.now() })),
	}
	const t0 = before.bench.now
	const activeEnd = activeFrames ? Math.max(lastActivity, t0 + actionMs) : t0 + actionMs
	const activeFrameTimes = frames.filter((time) => time >= t0 && time <= activeEnd + 50)
	const longTasks = after.bench.longTasks.slice(before.bench.longTasks).filter((task) => task.start >= t0 - 1)
	const events = after.bench.events.slice(before.bench.events)
	const wall = (endWall - before.wall) / 1000
	const cpu = (key) => ((after.cpu[key] - before.cpu[key]) / wall) * 100
	const newRequests = new Map([...tab.recorder.requests].filter(([key]) => !before.requestKeys.has(key)))
	const origin = Math.min(...[...newRequests.values()].map((request) => request.start))
	const network = newRequests.size ? summarizeNetwork(newRequests, origin) : null
	const delta = (key, scale = 1) => (after.metrics[key] - before.metrics[key]) * scale
	const frame = frameStats(activeFrameTimes)
	return {
		name,
		actionMs,
		settleMs: Math.max(0, lastActivity - t0),
		wallMs: endWall - before.wall,
		fps: frame.fps,
		frameMsP95: frame.frameMsP95,
		frameMsMax: frame.frameMsMax,
		droppedFramePct: frame.droppedPct,
		framesOver50ms: frame.over50ms,
		frameCount: frame.frames,
		longTaskCount: longTasks.length,
		longTaskTotalMs: longTasks.reduce((sum, task) => sum + task.duration, 0),
		longTaskMaxMs: Math.max(0, ...longTasks.map((task) => task.duration)),
		blockingMs: longTasks.reduce((sum, task) => sum + Math.max(0, task.duration - 50), 0),
		inputDelayMaxMs: events.length ? Math.max(...events.map((event) => event.duration)) : 0,
		inputDelayP75Ms: events.length ? percentile(events.map((event) => event.duration), 0.75) : 0,
		slowEventCount: events.length,
		cpuRendererPct: cpu("renderer"),
		cpuGpuPct: cpu("gpu"),
		cpuBrowserPct: cpu("browser"),
		scriptMs: delta("ScriptDuration", 1000),
		layoutMs: delta("LayoutDuration", 1000),
		recalcStyleMs: delta("RecalcStyleDuration", 1000),
		taskMs: delta("TaskDuration", 1000),
		layoutCount: delta("LayoutCount"),
		recalcStyleCount: delta("RecalcStyleCount"),
		canvasRedraws: after.bench.canvasClears - before.bench.canvasClears,
		resizeObserverCallbacks: after.bench.resizeCallbacks - before.bench.resizeCallbacks,
		resizeObserverMs: after.bench.resizeMs - before.bench.resizeMs,
		reactCommits: after.bench.reactCommits - before.bench.reactCommits,
		domNodesDelta: delta("Nodes"),
		heapDeltaMB: delta("JSHeapUsedSize", 1e-6),
		requests: network?.total.requests ?? 0,
		apiRequests: network?.api.count ?? 0,
		apiTransferred: network?.api.transferred ?? 0,
		apiMedianMs: network?.api.durationMsMedian ?? null,
		apiMaxMs: network?.api.durationMsMax ?? null,
		apiStalledP95Ms: network?.api.stalledMsP95 ?? null,
		apiWaves: network?.api.waves ?? 0,
		apiSpanMs: network ? network.api.lastEndMs - (network.api.firstStartMs ?? 0) : 0,
		apiDuplicates: network ? network.api.duplicates.reduce((sum, entry) => sum + entry.count - 1, 0) : 0,
		bytesTransferred: network?.total.transferred ?? 0,
		actionResult,
		trace: tracePath ? analyzeTrace(tracePath) : undefined,
		_network: network ? { calls: network.api.calls.slice(0, 80), resources: network.resources.slice(0, 40) } : undefined,
	}
}

export function ensureDir(relative) {
	mkdirSync(`${OUT_DIR}/${relative}`, { recursive: true })
}
