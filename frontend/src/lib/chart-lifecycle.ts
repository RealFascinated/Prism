import type * as Echarts from "@/lib/echarts"
import { resetThemeCache } from "@/lib/chart-theme"

export type EchartsModule = typeof Echarts

/** How far outside the scroll area, in px, a chart counts as near enough to be created. */
const nearMargin = 300

/** Charts created per animation frame; creating one costs tens of ms. */
const mountsPerFrame = 2

/** Resize passes: the first change of a burst runs at once, later ones at most this often, and a last one after this long without changes. */
const resizeThrottleMs = 250
const resizeSettleMs = 100

/** What the lifecycle drives for one chart container. */
export type ChartHandle = {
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
	/** The size changed while off screen or hidden and still has to be applied. */
	stale: boolean
	appliedWidth: number
	appliedHeight: number
	removed: boolean
}

let echartsModule: EchartsModule | undefined
let echartsPromise: Promise<EchartsModule> | undefined

/** Loads ECharts once, in its own chunk; pages without a chart never request it. */
export function loadEcharts() {
	echartsPromise ??= import("@/lib/echarts").then((module) => {
		echartsModule = module
		return module
	})
	return echartsPromise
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
		entry.stale = true
		return
	}
	entry.stale = false
	if (width !== entry.appliedWidth || height !== entry.appliedHeight) {
		entry.appliedWidth = width
		entry.appliedHeight = height
		entry.handle.resize(width, height)
	}
}

const dirtyEntries = new Set<Entry>()
let lastResizeAt = Number.NEGATIVE_INFINITY
let settleTimer: ReturnType<typeof setTimeout> | undefined

function flushResizes() {
	clearTimeout(settleTimer)
	settleTimer = undefined
	lastResizeAt = performance.now()
	const pending = [...dirtyEntries]
	dirtyEntries.clear()
	const sized = pending.map((entry) => ({
		entry,
		width: entry.handle.element.clientWidth,
		height: entry.handle.element.clientHeight,
	}))
	for (const { entry, width, height } of sized) {
		if (entry.removed || !entry.mounted) {
			continue
		}
		if (!entry.near || width === 0 || height === 0) {
			entry.stale = true
			continue
		}
		entry.stale = false
		if (width !== entry.appliedWidth || height !== entry.appliedHeight) {
			entry.appliedWidth = width
			entry.appliedHeight = height
			entry.handle.resize(width, height)
		}
	}
}

let sizeObserver: ResizeObserver | undefined

/** One observer for every chart; it batches all size changes of a frame into one pass. */
function createSizeObserver() {
	return new ResizeObserver(onResize)
}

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
	if (performance.now() - lastResizeAt >= resizeThrottleMs) {
		flushResizes()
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
		stale: false,
		appliedWidth: 0,
		appliedHeight: 0,
		removed: false,
	}
	entries.set(handle.element, entry)
	void loadEcharts().then(schedulePump)
	const visibilityObserver = visibilityObserverFor(scrollParent(handle.element))
	visibilityObserver.observe(handle.element)
	sizeObserver ??= createSizeObserver()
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
