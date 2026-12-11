/**
 * Auto-refresh request counts on the "Heavy refresh 10s" dashboard: with the tab visible and the page at the top,
 * scrolled to the bottom, and with the tab hidden behind another tab. One window of `--seconds` per scenario.
 * Usage: BENCH_BASE_URL=https://127.0.0.1:4521 node run-refresh.mjs [--seconds 35] [--out FILE]
 */
import { writeFileSync } from "node:fs"
import { parseArgs } from "node:util"
import { PATHS, PROFILES } from "./lib/config.mjs"
import { Tab, launchBrowser, sessionCookies, sleep } from "./lib/browser.mjs"

const { values } = parseArgs({ options: { seconds: { type: "string", default: "35" }, out: { type: "string" } } })
const seconds = Number(values.seconds)
const cookieJar = await sessionCookies()
const browser = await launchBrowser()
const context = await browser.createBrowserContext()
const tab = await Tab.open(context, PROFILES.desktop, { cookieJar })
await tab.goto(PATHS.dashboardRefresh)
await tab.settle({ quietMs: 1500 })
await sleep(2000)

const queryCount = () => [...tab.recorder.requests.values()].filter((request) => request.method === "POST" && /\/query$/.test(request.url)).length
const results = {}
const window = async (name) => {
	const before = queryCount()
	await sleep(seconds * 1000)
	results[name] = { seconds, queries: queryCount() - before }
	console.error(name, JSON.stringify(results[name]))
}

await window("top-visible")
await tab.page.evaluate(() => {
	const candidates = [...document.querySelectorAll("*")].filter((element) => ["auto", "scroll"].includes(getComputedStyle(element).overflowY) && element.scrollHeight > element.clientHeight + 100)
	const best = candidates.sort((a, b) => b.scrollHeight - b.clientHeight - (a.scrollHeight - a.clientHeight))[0]
	best?.scrollTo(0, best.scrollHeight)
})
await sleep(2500)
await window("scrolled-to-bottom")
const other = await context.newPage()
await other.goto("about:blank")
await other.bringToFront()
await sleep(1000)
results.hiddenState = await tab.page.evaluate(() => document.visibilityState)
await window("tab-hidden")
await tab.page.bringToFront()
await sleep(1000)
results.panels = await tab.page.evaluate(() => document.querySelectorAll("section").length)
if (values.out) {
	writeFileSync(values.out, JSON.stringify(results, null, 2))
}
console.log(JSON.stringify(results, null, 2))
await browser.close()
