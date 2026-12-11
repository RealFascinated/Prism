/**
 * Real touch checks for chart tooltips over CDP: a tap and a horizontal scrub must show a tooltip, a vertical
 * swipe must scroll the page without one. Usage: BENCH_BASE_URL=https://127.0.0.1:4512 node chart-touch-check.mjs
 */
import { PATHS, PROFILES } from "./lib/config.mjs"
import { Tab, launchBrowser, sessionCookies, sleep } from "./lib/browser.mjs"
import { waitRenderQuiet } from "./lib/interact.mjs"

const cookieJar = await sessionCookies()
const browser = await launchBrowser()
const context = await browser.createBrowserContext()
const tab = await Tab.open(context, { ...PROFILES.mobile, cpu: 1, network: null }, { cookieJar })
await tab.goto(`${PATHS.dashboard}?from=2026-11-20T00%3A00%3A00Z&to=2026-12-10T12%3A00%3A00Z`)
await tab.settle({ quietMs: 800 })
await waitRenderQuiet(tab, 500)
await tab.page.screenshot({ path: "/mnt/data/liam/claude/temp/perf-visual-b/touch-debug.png" })

const touch = (type, x, y) =>
	tab.cdp.send("Input.dispatchTouchEvent", { type, touchPoints: type === "touchEnd" ? [] : [{ x, y }] })
const tooltipVisible = () =>
	tab.page.evaluate(() =>
		[...document.querySelectorAll("div")].some(
			(element) => element.style.position === "absolute" && element.style.display !== "none" && element.style.opacity !== "0" && /tabular|min-width:140px|border-radius/.test(element.innerHTML.slice(0, 400)) && element.style.zIndex === "9999999"
		)
	)
const scrollTop = () => tab.page.evaluate(() => Math.max(...[...document.querySelectorAll("*")].map((element) => element.scrollTop)))
for (let position = 0; position < 20000 && !(await tab.page.$("canvas")); position += 300) {
	await tab.page.evaluate((top) => {
		const scroller = [...document.querySelectorAll("*")].find((element) => ["auto", "scroll"].includes(getComputedStyle(element).overflowY) && element.scrollHeight > element.clientHeight + 100)
		scroller?.scrollTo(0, top)
	}, position)
	await sleep(200)
}
await tab.page.waitForSelector("canvas", { timeout: 10000 })
const box = await tab.page.evaluate(() => {
	const canvas = document.querySelector("canvas")
	canvas.scrollIntoView({ block: "center" })
	const rect = canvas.parentElement.getBoundingClientRect()
	return { x: rect.x, y: rect.y, width: rect.width, height: rect.height }
})
await sleep(400)
const centerY = box.y + box.height * 0.45
const results = {}

await touch("touchStart", box.x + box.width * 0.5, centerY)
await sleep(40)
await touch("touchEnd")
await sleep(400)
results.tap = await tooltipVisible()

await touch("touchStart", box.x + box.width * 0.3, centerY)
await sleep(60)
const seen = new Set()
for (let step = 1; step <= 10; step++) {
	await touch("touchMove", box.x + box.width * (0.3 + step * 0.04), centerY)
	await sleep(50)
	seen.add(await tab.page.evaluate(() => [...document.querySelectorAll("div")].filter((element) => element.style.zIndex === "9999999").map((element) => element.innerText).join("|")))
}
results.scrubTooltipVisible = await tooltipVisible()
results.scrubDistinctTooltips = seen.size
await touch("touchEnd")
await sleep(300)

await tab.page.evaluate(() => document.body.dispatchEvent(new TouchEvent("touchstart", { bubbles: true, touches: [] })))
await sleep(300)
const before = await scrollTop()
await touch("touchStart", box.x + box.width * 0.5, centerY)
await sleep(60)
for (let step = 1; step <= 10; step++) {
	await touch("touchMove", box.x + box.width * 0.5 + step, centerY - step * 12)
	await sleep(20)
}
results.swipeTooltipVisible = await tooltipVisible()
await touch("touchEnd")
await sleep(300)
results.swipeScrolled = (await scrollTop()) !== before
results.swipeTooltipAfter = await tooltipVisible()
console.log(JSON.stringify(results))
await browser.close()
