import { readFileSync } from "node:fs"
import { percentile } from "./stats.mjs"

const compressibleMime = /^(text\/|application\/(javascript|json|.*\+json|xml)|image\/svg|font\/(ttf|otf)|application\/x-font)/
const shortUrl = (url) => url.replace(/^https?:\/\/[^/]+/, "").slice(0, 90)

function resourceKind(request) {
	if (request.type === "Document") {
		return "document"
	}
	if (request.type === "Script") {
		return "script"
	}
	if (request.type === "Stylesheet") {
		return "stylesheet"
	}
	if (request.type === "Font") {
		return "font"
	}
	if (request.type === "Image") {
		return "image"
	}
	if (request.type === "Fetch" || request.type === "XHR") {
		return "api"
	}
	return "other"
}

/** Reduces recorded requests to the waterfall figures: counts, bytes, critical path, API timings, caching, compression. */
export function summarizeNetwork(requestMap, originSeconds) {
	const all = [...requestMap.values()].filter((request) => !request.url.startsWith("data:") && !request.url.startsWith("blob:"))
	const toMs = (seconds) => (seconds - originSeconds) * 1000
	const rows = all.map((request) => {
		const timing = request.timing
		return {
			...request,
			kind: resourceKind(request),
			startMs: toMs(request.start),
			endMs: request.end ? toMs(request.end) : null,
			ttfbMs: request.responseStart ? (request.responseStart - request.start) * 1000 : null,
			stalledMs: timing && timing.sendStart >= 0 ? timing.sendStart : null,
			path: shortUrl(request.url),
		}
	})
	const byKind = {}
	for (const row of rows) {
		const entry = (byKind[row.kind] ??= { count: 0, transferred: 0, decoded: 0 })
		entry.count++
		entry.transferred += row.fromCache ? 0 : row.encoded
		entry.decoded += row.decoded
	}
	const total = {
		requests: rows.length,
		fromCache: rows.filter((row) => row.fromCache).length,
		transferred: rows.reduce((sum, row) => sum + (row.fromCache ? 0 : row.encoded), 0),
		decoded: rows.reduce((sum, row) => sum + row.decoded, 0),
		failed: rows.filter((row) => row.failed || row.status >= 400).length,
	}
	const lastEnd = Math.max(0, ...rows.map((row) => row.endMs ?? 0))

	const byUrl = new Map(rows.map((row) => [row.url, row]))
	const document = rows.find((row) => row.kind === "document")
	const parentOf = (row) => (row.initiatorUrl && row.initiatorUrl !== row.url ? byUrl.get(row.initiatorUrl) : row === document ? null : document)
	let critical = []
	for (const row of rows) {
		const chain = []
		const seen = new Set()
		for (let node = row; node && !seen.has(node); node = parentOf(node)) {
			seen.add(node)
			chain.unshift({ path: node.path, startMs: Math.round(node.startMs), endMs: node.endMs && Math.round(node.endMs), kind: node.kind, bytes: node.encoded })
		}
		const end = row.endMs ?? 0
		if (!critical.length || end > (critical.at(-1).endMs ?? 0) || (end === (critical.at(-1).endMs ?? 0) && chain.length > critical.length)) {
			critical = chain
		}
	}

	const api = rows
		.filter((row) => row.kind === "api" && row.url.includes("/api/"))
		.map((row) => ({ method: row.method, path: row.path, status: row.status, startMs: Math.round(row.startMs), endMs: row.endMs && Math.round(row.endMs), durationMs: row.endMs ? Math.round(row.endMs - row.startMs) : null, ttfbMs: row.ttfbMs && Math.round(row.ttfbMs), stalledMs: row.stalledMs && Math.round(row.stalledMs), bytes: row.encoded, decoded: row.decoded, key: `${row.method} ${row.url} ${row.postData ?? ""}` }))
	const groups = new Map()
	for (const call of api) {
		groups.set(call.key, [...(groups.get(call.key) ?? []), call])
	}
	const duplicates = [...groups.values()].filter((group) => group.length > 1).map((group) => ({ path: group[0].path, count: group.length }))
	const queryCalls = api.filter((call) => call.path.includes("/query"))
	const sortedStarts = api.map((call) => call.startMs).sort((first, second) => first - second)
	let waves = sortedStarts.length ? 1 : 0
	for (let index = 1; index < sortedStarts.length; index++) {
		if (sortedStarts[index] - sortedStarts[index - 1] > 300) {
			waves++
		}
	}

	const assets = rows.filter((row) => ["script", "stylesheet", "font", "image"].includes(row.kind) && !row.fromCache)
	const missingCache = assets.filter((row) => !row.headers?.["cache-control"] && !row.headers?.etag && !row.headers?.["last-modified"])
	const uncompressed = rows.filter((row) => row.headers && !row.headers["content-encoding"] && compressibleMime.test(row.mime ?? "") && row.decoded > 1400 && !row.fromCache)

	return {
		total,
		byKind,
		lastResponseEndMs: Math.round(lastEnd),
		criticalPath: { length: critical.length, endMs: critical.at(-1)?.endMs ?? null, chain: critical },
		api: {
			count: api.length,
			queryCount: queryCalls.length,
			transferred: api.reduce((sum, call) => sum + call.bytes, 0),
			decoded: api.reduce((sum, call) => sum + call.decoded, 0),
			durationMsMedian: percentile(api.map((call) => call.durationMs ?? 0), 0.5),
			durationMsP95: percentile(api.map((call) => call.durationMs ?? 0), 0.95),
			durationMsMax: Math.max(0, ...api.map((call) => call.durationMs ?? 0)),
			stalledMsP95: percentile(api.map((call) => call.stalledMs ?? 0), 0.95),
			ttfbMsMedian: percentile(api.map((call) => call.ttfbMs ?? 0), 0.5),
			firstStartMs: sortedStarts[0] ?? null,
			lastEndMs: Math.max(0, ...api.map((call) => call.endMs ?? 0)),
			waves,
			duplicates,
			calls: api.map(({ key, ...call }) => call),
		},
		caching: { assetsNotFromCache: assets.length, assetsWithNoCacheHeaders: missingCache.length, headersSeen: [...new Set(assets.map((row) => row.headers?.["cache-control"] ?? "(none)"))] },
		compression: { uncompressedTextResponses: uncompressed.length, uncompressedBytes: uncompressed.reduce((sum, row) => sum + row.decoded, 0), encodings: [...new Set(rows.map((row) => row.headers?.["content-encoding"] ?? "none"))], protocols: [...new Set(rows.map((row) => row.protocol).filter(Boolean))] },
		resources: rows.map((row) => ({ path: row.path, kind: row.kind, status: row.status, startMs: Math.round(row.startMs), endMs: row.endMs && Math.round(row.endMs), encoded: row.encoded, decoded: row.decoded, cache: row.headers?.["cache-control"], encoding: row.headers?.["content-encoding"], fromCache: !!row.fromCache })),
	}
}

/** First moment after `fcp` with a 5 s window holding no long task and at most two requests in flight (Lighthouse's TTI idea). */
export function computeTti({ fcp, longTasks, requests, observedUntil }) {
	if (fcp == null) {
		return null
	}
	const intervals = requests.filter((request) => request.endMs != null).map((request) => [request.startMs, request.endMs])
	const inflightAt = (time) => intervals.filter(([start, end]) => start <= time && end > time).length
	const tasks = [...longTasks].sort((first, second) => first.start - second.start)
	let candidate = fcp
	for (;;) {
		const windowEnd = candidate + 5000
		if (windowEnd > observedUntil) {
			return null
		}
		const blocking = tasks.find((task) => task.start + task.duration > candidate && task.start < windowEnd)
		let busyNetwork = null
		for (let time = candidate; time < windowEnd; time += 250) {
			if (inflightAt(time) > 2) {
				busyNetwork = time
			}
		}
		if (!blocking && busyNetwork === null) {
			return candidate
		}
		candidate = blocking ? blocking.start + blocking.duration : busyNetwork + 250
	}
}

export function blockingTime(longTasks, from, to) {
	return longTasks.filter((task) => task.start >= from && task.start + task.duration <= to + 1).reduce((sum, task) => sum + Math.max(0, task.duration - 50), 0)
}

const SCRIPT = new Set(["FunctionCall", "EvaluateScript", "v8.compile", "v8.run", "V8.Execute", "TimerFire", "FireAnimationFrame", "RunMicrotasks", "EventDispatch", "v8.callFunction", "v8.parseOnBackground", "v8.evaluateModule", "V8.HandleInterrupts", "V8.BytecodeBudgetInterrupt", "V8.StackGuard", "ResourceFinish", "FireIdleCallback", "HitTest"])
const RENDER = new Set(["UpdateLayoutTree", "Layout", "ScheduleStyleRecalculation", "RecalculateStyles", "LocalFrameView::performLayout", "LocalFrameView::RunPrePaintLifecyclePhase", "IntersectionObserverController::computeIntersections", "ResizeObserver", "UpdateLayer", "ComputeIntersections"])
const PAINT = new Set(["PrePaint", "Paint", "Layerize", "Commit", "CompositeLayers", "UpdateLayoutTreePaint", "RasterTask", "Decode Image", "ImageDecodeTask", "Layout.PaintAndUpdateAfterNative"])
const LOADING = new Set(["ParseHTML", "ResourceReceiveResponse", "ResourceReceivedData", "ResourceSendRequest", "XHRReadyStateChange", "ParseAuthorStyleSheet", "ResourceChangePriority", "ResourceWillSendRequest"])
function categoryOf(name) {
	if (name.includes("GC")) {
		return "gc"
	}
	if (SCRIPT.has(name)) {
		return "scripting"
	}
	if (RENDER.has(name)) {
		return "rendering"
	}
	if (PAINT.has(name)) {
		return "painting"
	}
	if (LOADING.has(name)) {
		return "loading"
	}
	return "other"
}

/** Reads a Chrome trace file and returns main-thread time split, GPU process time and frame stats. */
export function analyzeTrace(path, { fromTs, toTs } = {}) {
	const raw = JSON.parse(readFileSync(path, "utf8"))
	const events = Array.isArray(raw) ? raw : raw.traceEvents
	const processNames = new Map()
	const threadNames = new Map()
	for (const event of events) {
		if (event.ph === "M" && event.name === "process_name") {
			processNames.set(event.pid, event.args.name)
		}
		if (event.ph === "M" && event.name === "thread_name") {
			threadNames.set(`${event.pid}:${event.tid}`, event.args.name)
		}
	}
	const inWindow = (event) => (fromTs == null || event.ts >= fromTs) && (toTs == null || event.ts <= toTs)
	const complete = events.filter((event) => event.ph === "X" && inWindow(event))
	const rendererMain = new Map()
	for (const event of complete) {
		if (threadNames.get(`${event.pid}:${event.tid}`) === "CrRendererMain") {
			rendererMain.set(event.pid, (rendererMain.get(event.pid) ?? 0) + 1)
		}
	}
	const rendererPid = [...rendererMain.entries()].sort((first, second) => second[1] - first[1])[0]?.[0]
	const onMain = complete.filter((event) => event.pid === rendererPid && threadNames.get(`${event.pid}:${event.tid}`) === "CrRendererMain")
	const taskUs = onMain.filter((event) => event.name === "ThreadControllerImpl::RunTask").reduce((sum, event) => sum + event.dur, 0)
	const mainEvents = onMain.filter((event) => event.name !== "ThreadControllerImpl::RunTask" && event.cat !== "toplevel" && !event.cat.includes("toplevel")).sort((first, second) => first.ts - second.ts || second.dur - first.dur)
	const nameTotals = {}

	const selfMs = { scripting: 0, rendering: 0, painting: 0, loading: 0, gc: 0, other: 0 }
	const stack = []
	const close = (until) => {
		while (stack.length && stack.at(-1).end <= until) {
			const done = stack.pop()
			const self = (done.event.dur - done.childTime) / 1000
			selfMs[categoryOf(done.event.name)] += self
			if (categoryOf(done.event.name) === "other") {
				nameTotals[done.event.name] = (nameTotals[done.event.name] ?? 0) + self
			}
			if (stack.length) {
				stack.at(-1).childTime += done.event.dur
			}
		}
	}
	for (const event of mainEvents) {
		close(event.ts)
		stack.push({ event, end: event.ts + event.dur, childTime: 0 })
	}
	close(Infinity)
	const categorized = Object.values(selfMs).reduce((total, value) => total + value, 0)
	selfMs.untraced = Math.max(0, taskUs / 1000 - categorized)

	const threadBusy = (pid, filter) => {
		const result = {}
		for (const event of complete) {
			if (event.pid === pid && event.name === "ThreadControllerImpl::RunTask") {
				const name = threadNames.get(`${event.pid}:${event.tid}`) ?? "?"
				if (!filter || filter(name)) {
					result[name] = (result[name] ?? 0) + event.dur / 1000
				}
			}
		}
		return result
	}
	const gpuPid = [...processNames.entries()].find(([, name]) => name === "GPU Process")?.[0]
	const gpuThreads = gpuPid ? threadBusy(gpuPid) : {}
	const rendererThreads = threadBusy(rendererPid, (name) => /Compositor|Raster|TileWorker|CrRendererMain/.test(name))
	const browserPid = [...processNames.entries()].find(([, name]) => name === "Browser")?.[0]
	const browserThreads = browserPid ? threadBusy(browserPid, (name) => /CrBrowserMain|Viz|Compositor/.test(name)) : {}

	const drawTimes = events.filter((event) => inWindow(event) && (event.name === "Display::DrawAndSwap" || event.name === "DrawFrame") && event.ph !== "M").map((event) => event.ts).sort((first, second) => first - second)
	const drawAndSwap = events.filter((event) => inWindow(event) && event.name === "Display::DrawAndSwap").map((event) => event.ts).sort((first, second) => first - second)
	const frameTimes = drawAndSwap.length > 2 ? drawAndSwap : drawTimes
	const gaps = frameTimes.slice(1).map((time, index) => (time - frameTimes[index]) / 1000)
	const spanS = frameTimes.length > 1 ? (frameTimes.at(-1) - frameTimes[0]) / 1e6 : 0
	const sum = (object) => Object.values(object).reduce((total, value) => total + value, 0)
	return {
		rendererMainBusyMs: taskUs / 1000,
		otherTop: Object.entries(nameTotals).sort((first, second) => second[1] - first[1]).slice(0, 8).map(([name, ms]) => [name, Math.round(ms)]),
		mainThreadSelfMs: selfMs,
		gpuProcessBusyMs: sum(gpuThreads),
		gpuThreadsMs: gpuThreads,
		rendererThreadsMs: rendererThreads,
		browserThreadsMs: browserThreads,
		compositedFrames: frameTimes.length,
		compositedFps: spanS > 0 ? (frameTimes.length - 1) / spanS : null,
		frameGapP95Ms: percentile(gaps, 0.95),
		frameGapMaxMs: gaps.length ? Math.max(...gaps) : null,
		gapsOver34ms: gaps.filter((gap) => gap > 34).length,
		processes: Object.fromEntries(processNames),
		eventCount: events.length,
	}
}

/** Frame stats from requestAnimationFrame timestamps sampled in the page. */
export function frameStats(timestamps) {
	if (timestamps.length < 3) {
		return { frames: timestamps.length, fps: null }
	}
	const gaps = timestamps.slice(1).map((time, index) => time - timestamps[index])
	const span = (timestamps.at(-1) - timestamps[0]) / 1000
	return {
		frames: timestamps.length,
		fps: (timestamps.length - 1) / span,
		frameMsMedian: percentile(gaps, 0.5),
		frameMsP95: percentile(gaps, 0.95),
		frameMsMax: Math.max(...gaps),
		dropped: gaps.filter((gap) => gap > 25).length,
		droppedPct: (gaps.filter((gap) => gap > 25).length / gaps.length) * 100,
		over50ms: gaps.filter((gap) => gap > 50).length,
	}
}
