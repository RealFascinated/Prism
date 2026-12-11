/**
 * Hovers (desktop) or taps (mobile) every chart at several points, in several scroll and zoom states, and
 * measures where the tooltip lands: it must exist, be visible, intersect the viewport and sit near the pointer.
 * Usage: BENCH_BASE_URL=https://127.0.0.1:4512 node chart-tooltip-check.mjs [--profile desktop|mobile] [--zoom 1]
 *        [--dashboard heavy|visual] [--scenario top|center|bottom|window]
 * Prints one JSON line per measurement and a pass/fail summary per scenario.
 */
import { parseArgs } from "node:util"
import { PATHS, PROFILES } from "./lib/config.mjs"
import { Tab, launchBrowser, sessionCookies, sleep } from "./lib/browser.mjs"
import { waitRenderQuiet } from "./lib/interact.mjs"

const { values } = parseArgs({
	options: {
		profile: { type: "string", default: "desktop" },
		zoom: { type: "string", default: "1" },
		dashboard: { type: "string", default: "heavy" },
		scenarios: { type: "string", default: "top,center,bottom" },
		limit: { type: "string", default: "40" },
	},
})
const profile = { ...PROFILES[values.profile], cpu: 1, network: null }
const zoom = Number(values.zoom)
const paths = {
	heavy: `${PATHS.dashboard}?from=2026-11-20T00%3A00%3A00Z&to=2026-12-10T12%3A00%3A00Z`,
	visual: `/bench/bench-large/dashboards/${process.env.VISUAL_ID ?? "01a263ce-6f52-7182-bfd6-692add85315a"}`,
}
const maxDistance = values.profile === "mobile" ? 60 : 30
const points = [
	{ x: 0.3, y: 0.4 },
	{ x: 0.6, y: 0.6 },
	{ x: 0.88, y: 0.5 },
]
/** Charts whose tooltip follows an item (pies) show nothing between items, so they are scanned on a grid. */
const scanPoints = []
for (let row = 1; row <= 6; row++) {
	for (let column = 1; column <= 8; column++) {
		scanPoints.push({ x: column / 9, y: row / 7 })
	}
}

const cookieJar = await sessionCookies()
const browser = await launchBrowser()
const context = await browser.createBrowserContext()
const tab = await Tab.open(context, profile, { cookieJar })
tab.page.on("pageerror", (error) => console.log("PAGEERROR", String(error).slice(0, 300)))
if (zoom !== 1) {
	await tab.cdp.send("Emulation.setDeviceMetricsOverride", {
		width: Math.round(profile.width / zoom),
		height: Math.round(profile.height / zoom),
		deviceScaleFactor: profile.deviceScaleFactor * zoom,
		mobile: profile.mobile,
	})
}
await tab.goto(paths[values.dashboard])
await tab.settle({ quietMs: 800 })
await tab.page.addStyleTag({ content: "div.tabular-nums{visibility:hidden !important}" })
await tab.page.evaluate(() => {
	const candidates = [...document.querySelectorAll("*")].filter(
		(element) => ["auto", "scroll"].includes(getComputedStyle(element).overflowY) && element.scrollHeight > element.clientHeight + 100
	)
	candidates.sort((first, second) => second.scrollHeight - second.clientHeight - (first.scrollHeight - first.clientHeight))[0].setAttribute("data-bench-scroll", "1")
})
const scrollHeight = await tab.page.evaluate(() => document.querySelector("[data-bench-scroll]").scrollHeight)
for (let position = 0; position < scrollHeight; position += 300) {
	await tab.page.evaluate((top) => document.querySelector("[data-bench-scroll]").scrollTo(0, top), position)
	await sleep(120)
}
await waitRenderQuiet(tab, 500)

const count = await tab.page.evaluate(() => document.querySelectorAll("canvas").length)
const step = Math.max(1, Math.ceil(count / Number(values.limit)))
const results = []
const debug = process.env.DEBUG === "1"

for (const scenario of values.scenarios.split(",")) {
	for (let index = 0; index < count; index += step) {
		const box = await tab.page.evaluate(
			({ index, scenario }) => {
				const canvas = document.querySelectorAll("canvas")[index]
				canvas.scrollIntoView({ block: scenario === "top" ? "start" : scenario === "bottom" ? "end" : "center" })
				const rect = canvas.parentElement.getBoundingClientRect()
				return { x: rect.x, y: rect.y, width: rect.width, height: rect.height }
			},
			{ index, scenario }
		)
		await sleep(500)
		const live = await tab.page.evaluate((index) => {
			const rect = document.querySelectorAll("canvas")[index].parentElement.getBoundingClientRect()
			return { x: rect.x, y: rect.y, width: rect.width, height: rect.height }
		}, index)
		const view = await tab.page.evaluate(() => ({ width: window.innerWidth, height: window.innerHeight }))
		const title = await tab.page.evaluate((index) => document.querySelectorAll("canvas")[index].parentElement.closest("[class*=card]")?.innerText.split("\n")[0].slice(0, 40), index)
		if (process.env.TITLE && !title?.startsWith(process.env.TITLE)) {
			continue
		}
		const measure = async (point, pointIndex) => {
			const x = live.x + live.width * point.x
			const y = live.y + live.height * point.y
			if (y < 4 || y > view.height - 4) {
				return undefined
			}
			await tab.page.evaluate(() => document.body.dispatchEvent(new TouchEvent("touchstart", { bubbles: true, touches: [] })))
			await tab.page.mouse.move(2, 2)
			await sleep(200)
			if (profile.mobile) {
				await tab.cdp.send("Input.dispatchTouchEvent", { type: "touchStart", touchPoints: [{ x, y }] })
				await sleep(40)
				await tab.cdp.send("Input.dispatchTouchEvent", { type: "touchEnd", touchPoints: [] })
			} else {
				await tab.page.mouse.move(x - 4, y - 4)
				await tab.page.mouse.move(x, y, { steps: 3 })
			}
			await sleep(450)
			const tooltip = await tab.page.evaluate(() => {
				const found = [...document.querySelectorAll("div")].filter((element) => element.style.zIndex === "9999999")
				const visible = found.filter((element) => {
					const style = getComputedStyle(element)
					return style.display !== "none" && style.visibility !== "hidden" && style.opacity !== "0" && element.offsetWidth > 0 && element.innerText.trim() !== ""
				})
				const element = visible[visible.length - 1]
				if (!element) {
					return { exists: found.length > 0, visible: false }
				}
				const rect = element.getBoundingClientRect()
				return { exists: true, visible: true, left: rect.left, top: rect.top, right: rect.right, bottom: rect.bottom }
			})
			let distance = null
			let inViewport = false
			if (tooltip.visible) {
				const dx = Math.max(tooltip.left - x, 0, x - tooltip.right)
				const dy = Math.max(tooltip.top - y, 0, y - tooltip.bottom)
				distance = Math.round(Math.hypot(dx, dy))
				inViewport = tooltip.right > 0 && tooltip.bottom > 0 && tooltip.left < view.width && tooltip.top < view.height
			}
			if (debug) {
				console.log(JSON.stringify({ index, x: Math.round(x), y: Math.round(y), live, view, tooltip }))
			}
			const pass = tooltip.visible && inViewport && distance <= maxDistance
			return { scenario, chart: index, title, point: pointIndex, pass, visible: tooltip.visible, distance, inViewport }
		}
		const first = []
		for (const [pointIndex, point] of points.entries()) {
			const result = await measure(point, pointIndex)
			if (result) {
				first.push(result)
			}
		}
		if (first.some((result) => result.visible)) {
			first.splice(0, first.length, ...first.filter((result) => result.visible))
		} else if (first.length > 0) {
			const hits = []
			for (const [pointIndex, point] of scanPoints.entries()) {
				const result = await measure(point, 100 + pointIndex)
				if (result?.visible) {
					hits.push(result)
					if (hits.length >= 2) {
						break
					}
				}
			}
			first.splice(0, first.length, ...(hits.length > 0 ? hits : first))
		}
		results.push(...first)
	}
}
for (const result of results) {
	if (!result.pass) {
		console.log(JSON.stringify(result))
	}
}
const summary = {}
for (const result of results) {
	const bucket = (summary[result.scenario] ??= { total: 0, pass: 0, hidden: 0, far: 0, distances: [] })
	bucket.total++
	bucket.pass += result.pass ? 1 : 0
	bucket.hidden += result.visible ? 0 : 1
	bucket.far += result.visible && !result.pass ? 1 : 0
	if (result.distance != null) {
		bucket.distances.push(result.distance)
	}
}
for (const bucket of Object.values(summary)) {
	bucket.distances.sort((first, second) => first - second)
	bucket.medianDistance = bucket.distances[Math.floor(bucket.distances.length / 2)]
	bucket.maxDistance = bucket.distances.at(-1)
	delete bucket.distances
}
console.log(JSON.stringify({ profile: values.profile, zoom, dashboard: values.dashboard, charts: count, summary }))
await browser.close()
