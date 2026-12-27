import type * as Echarts from "@/lib/charts/echarts"
import { chartFontFamily, resetThemeCache } from "@/lib/charts/chart-theme"

export type EchartsModule = typeof Echarts

/** How far outside the scroll area, in px, a chart counts as near enough to be created. */
const nearMargin = 300

/** Charts created per animation frame; creating one costs tens of ms. */
const mountsPerFrame = 2

/** Charts are resized once the container sizes have not changed for this long; redrawing every chart on each step of a window drag pins the main thread. */
const resizeSettleMs = 150

type ChartHandle = {
	element: HTMLElement
	/** Creates the chart; runs once, from the frame queue, when the element is first near the viewport. */
	mount: (echarts: EchartsModule) => void
	/** Resizes the created chart; only called while the element is near and has a size. */
	resize: (width: number, height: number) => void
	/** Reports whether the element is near the viewport, after the chart was created. */
	nearChanged: (near: boolean) => void
}

type Entry = {
	handle: ChartHandle
	near: boolean
	mounted: boolean
	queued: boolean
	appliedWidth: number
	appliedHeight: number
	removed: boolean
}

let echartsModule: EchartsModule | undefined
let echartsLoading = false

const longestRetryDelay = 60_000

/**
 * Loads ECharts once, in its own chunk; pages without a chart never request it. The font is loaded
 * first because a canvas keeps the fallback font it was drawn with; without it charts still draw.
 * A failed load is tried again, less and less often, while there are charts on the page, so a dropped
 * connection does not leave them blank until a reload.
 *
 * @param retryDelay milliseconds to wait before the next try if this one fails
 */
function loadEcharts(retryDelay = 2_000) {
	if (echartsLoading || echartsModule) {
		return
	}
	echartsLoading = true
	Promise.all([
		import("@/lib/charts/echarts"),
		document.fonts.load(`12px ${chartFontFamily}`).catch(() => []),
	]).then(
		([module]) => {
			echartsModule = module
			schedulePump()
		},
		() => {
			setTimeout(() => {
				echartsLoading = false
				if (entries.size > 0) {
					loadEcharts(Math.min(retryDelay * 2, longestRetryDelay))
				}
			}, retryDelay)
		}
	)
}

const entries = new Map<Element, Entry>()
const mountQueue: { entry: Entry; distance: number }[] = []
let pumpScheduled = false

function schedulePump() {
	if (pumpScheduled || mountQueue.length === 0 || !echartsModule) {
		return
	}
	pumpScheduled = true
	requestAnimationFrame(pump)
}

function pump() {
	pumpScheduled = false
	const echarts = echartsModule
	if (!echarts) {
		return
	}
	for (let created = 0; created < mountsPerFrame && mountQueue.length > 0;) {
		const { entry } = mountQueue.shift()!
		entry.queued = false
		if (entry.removed || !entry.near) {
			continue
		}
		entry.mounted = true
		entry.appliedWidth = entry.handle.element.clientWidth
		entry.appliedHeight = entry.handle.element.clientHeight
		entry.handle.mount(echarts)
		created++
	}
	schedulePump()
}

function enqueueMount(entry: Entry, distance: number) {
	entry.queued = true
	const position = mountQueue.findIndex((queued) => queued.distance > distance)
	mountQueue.splice(position === -1 ? mountQueue.length : position, 0, {
		entry,
		distance,
	})
	schedulePump()
}

const visibilityObservers = new Map<Element | null, IntersectionObserver>()

/** The nearest ancestor that scrolls vertically; a margin only reaches charts inside it when it is the observer's root. */
function scrollParent(element: HTMLElement) {
	for (
		let parent = element.parentElement;
		parent && parent !== document.body;
		parent = parent.parentElement
	) {
		const { overflowY } = getComputedStyle(parent)
		if (overflowY === "auto" || overflowY === "scroll") {
			return parent
		}
	}
	return null
}

function visibilityObserverFor(root: Element | null) {
	let observer = visibilityObservers.get(root)
	if (!observer) {
		observer = new IntersectionObserver(onIntersection, {
			root,
			rootMargin: `${nearMargin}px`,
		})
		visibilityObservers.set(root, observer)
	}
	return observer
}

function onIntersection(records: IntersectionObserverEntry[]) {
	for (const record of records) {
		const entry = entries.get(record.target)
		if (!entry) {
			continue
		}
		entry.near = record.isIntersecting
		if (!entry.near) {
			if (entry.mounted) {
				entry.handle.nearChanged(false)
			}
			continue
		}
		if (!entry.mounted) {
			if (entry.queued) {
				continue
			}
			const bounds = record.rootBounds
			const box = record.boundingClientRect
			enqueueMount(
				entry,
				bounds
					? Math.max(0, bounds.top - box.bottom, box.top - bounds.bottom)
					: 0
			)
		} else {
			applySize(entry)
			entry.handle.nearChanged(true)
		}
	}
}

function applySize(entry: Entry) {
	const { element } = entry.handle
	const width = element.clientWidth
	const height = element.clientHeight
	if (width === 0 || height === 0) {
		return
	}
	if (width !== entry.appliedWidth || height !== entry.appliedHeight) {
		entry.appliedWidth = width
		entry.appliedHeight = height
		entry.handle.resize(width, height)
	}
}

const dirtyEntries = new Set<Entry>()
let settleTimer: ReturnType<typeof setTimeout> | undefined

/** A resized chart redraws everything and costs tens of ms; the pass stops for the frame once it has spent this long. */
const resizeFrameBudgetMs = 24

type PendingResize = { entry: Entry; width: number; height: number }
let pendingResizes: PendingResize[] = []
let resizeFrameScheduled = false

function applyPendingResizes() {
	resizeFrameScheduled = false
	const started = performance.now()
	while (
		pendingResizes.length > 0 &&
		performance.now() - started < resizeFrameBudgetMs
	) {
		const { entry, width, height } = pendingResizes.shift()!
		if (entry.removed || !entry.mounted || !entry.near) {
			continue
		}
		if (width !== entry.appliedWidth || height !== entry.appliedHeight) {
			entry.appliedWidth = width
			entry.appliedHeight = height
			entry.handle.resize(width, height)
		}
	}
	if (pendingResizes.length > 0) {
		resizeFrameScheduled = true
		requestAnimationFrame(applyPendingResizes)
	}
}

/** Distance in px between the element and the viewport; 0 while it is on screen. */
function distanceFromViewport(element: HTMLElement) {
	const box = element.getBoundingClientRect()
	return Math.max(0, -box.bottom, box.top - window.innerHeight)
}

/** Reads every changed size in one pass, then resizes the charts a few per frame, the ones on screen first. */
function flushResizes() {
	clearTimeout(settleTimer)
	settleTimer = undefined
	const queued = [...dirtyEntries]
	dirtyEntries.clear()
	const measured = queued.map((entry) => ({
		entry,
		width: entry.handle.element.clientWidth,
		height: entry.handle.element.clientHeight,
		distance: distanceFromViewport(entry.handle.element),
	}))
	const queuedEntries = new Set(queued)
	pendingResizes = pendingResizes.filter(
		({ entry }) => !queuedEntries.has(entry)
	)
	const changed: (PendingResize & { distance: number })[] = []
	for (const measurement of measured) {
		const { entry, width, height } = measurement
		if (entry.removed || !entry.mounted) {
			continue
		}
		if (!entry.near || width === 0 || height === 0) {
			continue
		}
		if (width !== entry.appliedWidth || height !== entry.appliedHeight) {
			changed.push(measurement)
		}
	}
	changed.sort((first, second) => first.distance - second.distance)
	pendingResizes.push(...changed)
	if (pendingResizes.length > 0 && !resizeFrameScheduled) {
		resizeFrameScheduled = true
		requestAnimationFrame(applyPendingResizes)
	}
}

/** One observer for every chart; it collects size changes and the charts are resized together once they stop. */
let sizeObserver: ResizeObserver | undefined

function onResize(records: ResizeObserverEntry[]) {
	for (const record of records) {
		const entry = entries.get(record.target)
		if (entry?.mounted) {
			dirtyEntries.add(entry)
		}
	}
	if (dirtyEntries.size === 0) {
		return
	}
	clearTimeout(settleTimer)
	settleTimer = setTimeout(flushResizes, resizeSettleMs)
}

/**
 * Hands a chart container to the shared lifecycle: it creates the chart once the
 * container is within the margin of the viewport (a couple per frame, nearest
 * first), resizes it from one shared observer and skips resizing while it is off
 * screen. Nothing is created for containers that are never scrolled near.
 *
 * @returns a function that stops driving the container
 */
export function registerChart(handle: ChartHandle) {
	const entry: Entry = {
		handle,
		near: false,
		mounted: false,
		queued: false,
		appliedWidth: 0,
		appliedHeight: 0,
		removed: false,
	}
	entries.set(handle.element, entry)
	loadEcharts()
	const visibilityObserver = visibilityObserverFor(scrollParent(handle.element))
	visibilityObserver.observe(handle.element)
	sizeObserver ??= new ResizeObserver(onResize)
	const resizeObserver = sizeObserver
	resizeObserver.observe(handle.element)
	return () => {
		entry.removed = true
		entries.delete(handle.element)
		dirtyEntries.delete(entry)
		visibilityObserver.unobserve(handle.element)
		resizeObserver.unobserve(handle.element)
	}
}

const themeListeners = new Set<() => void>()
let themeObserver: MutationObserver | undefined

/** Calls `listener` when the theme classes or styles on the root element change. */
export function subscribeToTheme(listener: () => void) {
	themeListeners.add(listener)
	themeObserver ??= new MutationObserver(() => {
		resetThemeCache()
		for (const notify of themeListeners) {
			notify()
		}
	})
	themeObserver.observe(document.documentElement, {
		attributes: true,
		attributeFilter: ["class", "style"],
	})
	return () => {
		themeListeners.delete(listener)
		if (themeListeners.size === 0) {
			themeObserver?.disconnect()
		}
	}
}
