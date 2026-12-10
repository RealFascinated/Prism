/**
 * Script injected into every document before the app runs. Collects paint, layout shift, long task, event timing
 * and DOM activity data without changing the app. `react: true` also installs a React DevTools hook that counts
 * which components render on each commit (use with the unminified build, names are mangled otherwise).
 */
export function instrumentation({ react }) {
	return `(${function (reactMode) {
		const bench = (window.__bench = {
			lcp: [],
			paints: {},
			cls: 0,
			clsEntries: [],
			longTasks: [],
			events: [],
			resizeCallbacks: 0,
			resizeMs: 0,
			canvasClears: 0,
			lastActivity: 0,
			mutations: 0,
			reactCommits: 0,
			renders: {},
			frames: [],
			maxFooters: 0,
			footerTimeline: [],
			maxCanvases: 0,
			canvasTimeline: [],
			sampling: false,
		})
		const observe = (type, callback, extra) => {
			try {
				new PerformanceObserver((list) => list.getEntries().forEach(callback)).observe({ type, buffered: true, ...extra })
			} catch (error) {
				bench["unsupported_" + type] = String(error)
			}
		}
		observe("largest-contentful-paint", (entry) =>
			bench.lcp.push({
				time: entry.startTime,
				size: entry.size,
				tag: entry.element ? entry.element.tagName + (entry.element.className && typeof entry.element.className === "string" ? "." + entry.element.className.slice(0, 50) : "") : null,
				url: entry.url,
			})
		)
		observe("paint", (entry) => (bench.paints[entry.name] = entry.startTime))
		observe("layout-shift", (entry) => {
			if (!entry.hadRecentInput) {
				bench.cls += entry.value
				bench.clsEntries.push({
					time: entry.startTime,
					value: entry.value,
					nodes: (entry.sources || []).map((source) => (source.node ? source.node.nodeName + "." + String(source.node.className || "").slice(0, 40) : "?")),
				})
			}
		})
		observe("longtask", (entry) => bench.longTasks.push({ start: entry.startTime, duration: entry.duration }))
		observe("event", (entry) => bench.events.push({ name: entry.name, start: entry.startTime, duration: entry.duration, processingStart: entry.processingStart, processingEnd: entry.processingEnd }), { durationThreshold: 16 })

		const touch = () => (bench.lastActivity = performance.now())
		const startMutationObserver = () => {
			new MutationObserver((records) => {
				bench.mutations += records.length
				touch()
				const footers = document.querySelectorAll("div.tabular-nums").length
				if (footers > bench.maxFooters) {
					bench.maxFooters = footers
					bench.footerTimeline.push([performance.now(), footers])
				}
				const canvases = document.querySelectorAll("canvas").length
				if (canvases > bench.maxCanvases) {
					bench.maxCanvases = canvases
					bench.canvasTimeline.push([performance.now(), canvases])
				}
			}).observe(document.documentElement, { subtree: true, childList: true, attributes: true, characterData: true })
		}
		if (document.documentElement) {
			startMutationObserver()
		} else {
			document.addEventListener("DOMContentLoaded", startMutationObserver)
		}
		const clearRect = CanvasRenderingContext2D.prototype.clearRect
		CanvasRenderingContext2D.prototype.clearRect = function (...args) {
			if (this.canvas.width > 100 && this.canvas.height > 60) {
				bench.canvasClears++
				touch()
			}
			return clearRect.apply(this, args)
		}
		const NativeResizeObserver = window.ResizeObserver
		window.ResizeObserver = class extends NativeResizeObserver {
			constructor(callback) {
				super((entries, observer) => {
					const start = performance.now()
					try {
						callback(entries, observer)
					} finally {
						bench.resizeCallbacks++
						bench.resizeMs += performance.now() - start
					}
				})
			}
		}
		bench.startFrames = () => {
			bench.frames = []
			bench.sampling = true
			const tick = (time) => {
				if (!bench.sampling) {
					return
				}
				bench.frames.push(time)
				requestAnimationFrame(tick)
			}
			requestAnimationFrame(tick)
		}
		bench.stopFrames = () => {
			bench.sampling = false
			return bench.frames
		}
		if (reactMode) {
			const walk = (fiber) => {
				for (let node = fiber; node; node = node.sibling) {
					if (node.subtreeFlags === 0 && !(node.flags & 1)) {
						continue
					}
					if ((node.flags & 1) && (node.tag === 0 || node.tag === 1 || node.tag === 11 || node.tag === 14 || node.tag === 15)) {
						const type = node.type && (node.type.type || node.type.render || node.type)
						const name = (type && (type.displayName || type.name)) || "anonymous"
						bench.renders[name] = (bench.renders[name] || 0) + 1
					}
					if (node.child && (node.subtreeFlags & 1 || node.subtreeFlags === undefined)) {
						walk(node.child)
					}
				}
			}
			window.__REACT_DEVTOOLS_GLOBAL_HOOK__ = {
				supportsFiber: true,
				renderers: new Map(),
				inject() {
					return 1
				},
				onCommitFiberRoot(id, root) {
					bench.reactCommits++
					walk(root.current)
				},
				onCommitFiberUnmount() {},
				onPostCommitFiberRoot() {},
				checkDCE() {},
			}
		}
	}.toString()})(${react ? "true" : "false"})`
}
