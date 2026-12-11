/**
 * React render counts per interaction on the Heavy dashboard, from the unminified build (component names).
 * Usage: BENCH_BASE_URL=https://127.0.0.1:4523 node run-renders.mjs [--profile desktop] [--out FILE]
 * Each scenario reports the number of component renders (commits and per-component renders) it caused.
 */
import { writeFileSync } from "node:fs"
import { parseArgs } from "node:util"
import { HEAVY_DATA_PANELS, PATHS, PROFILES } from "./lib/config.mjs"
import { Tab, launchBrowser, sessionCookies, sleep } from "./lib/browser.mjs"
import { clickByText, clickSelector, waitRenderQuiet } from "./lib/interact.mjs"

const { values } = parseArgs({ options: { profile: { type: "string", default: "desktop" }, out: { type: "string" } } })
const profile = PROFILES[values.profile]
const watched = ["PanelCard", "PanelTitleBar", "PanelContent", "TimeSeriesChart", "PieChart", "GridFrame", "PlainGrid", "DashboardGrid", "Controls", "Hint", "TooltipTrigger", "DropdownMenu", "DraggableCore", "Resizable", "GridItem", "RowHeader", "DashboardRow", "SidebarDashboardItem"]

const cookieJar = await sessionCookies()
const browser = await launchBrowser()
const context = await browser.createBrowserContext()
const tab = await Tab.open(context, profile, { cookieJar, react: true })
await tab.goto(PATHS.dashboard)
await tab.settle({ expectFooters: HEAVY_DATA_PANELS, quietMs: profile.network ? 1500 : 800 })
await sleep(1500)

const snapshot = () => tab.page.evaluate(() => ({ commits: window.__bench.reactCommits, renders: { ...window.__bench.renders } }))
const results = {}
const scenario = async (name, action, { network = false } = {}) => {
	await waitRenderQuiet(tab, 500)
	const requestsBefore = tab.recorder.requests.size
	const before = await snapshot()
	await action()
	if (network) {
		await sleep(300)
		while (tab.recorder.inflight > 0 || Date.now() - tab.recorder.lastEvent < 600) {
			await sleep(100)
		}
	}
	await waitRenderQuiet(tab, 700)
	const after = await snapshot()
	const counts = Object.fromEntries(watched.map((component) => [component, (after.renders[component] ?? 0) - (before.renders[component] ?? 0)]))
	const total = Object.values(after.renders).reduce((sum, count) => sum + count, 0) - Object.values(before.renders).reduce((sum, count) => sum + count, 0)
	results[name] = { commits: after.commits - before.commits, totalRenders: total, requests: tab.recorder.requests.size - requestsBefore, ...counts }
	console.error(name, JSON.stringify(results[name]))
}

await scenario("hover", async () => {
	for (let index = 0; index < 3; index++) {
		const rect = await tab.page.evaluate((chartIndex) => {
			const canvas = document.querySelectorAll("canvas")[chartIndex]
			canvas.scrollIntoView({ block: "center" })
			const box = canvas.getBoundingClientRect()
			return { x: box.x, y: box.y, width: box.width, height: box.height }
		}, index)
		await sleep(150)
		for (let step = 0; step < 36; step++) {
			await tab.page.mouse.move(rect.x + 8 + ((rect.width - 16) * step) / 35, rect.y + rect.height * (0.3 + 0.4 * ((step % 7) / 6)))
			await sleep(16)
		}
	}
})
await scenario(
	"range-change",
	async () => {
		await clickSelector(tab, '[aria-label="Choose time range"]')
		await sleep(250)
		await clickByText(tab, "button, [role=button], [role=option], li", "Last 7 days")
	},
	{ network: true }
)
await scenario("resize", async () => {
	for (const width of [1200, 1000, 600, 1000, 1440]) {
		await tab.cdp.send("Emulation.setDeviceMetricsOverride", { width, height: profile.height, deviceScaleFactor: profile.deviceScaleFactor, mobile: false })
		await sleep(300)
		await waitRenderQuiet(tab, 300)
	}
})
await scenario("row-toggle", async () => {
	await tab.page.evaluate(() => document.querySelectorAll("[data-bench-scroll]")[0]?.scrollTo(0, 0))
	await clickSelector(tab, 'button[aria-expanded="true"]:has(h2)')
	await sleep(300)
	await clickSelector(tab, 'button[aria-expanded="false"]:has(h2)')
})
if (!profile.mobile) {
	await scenario("edit-enter", () => clickByText(tab, "button", "Edit"), { network: true })
	await scenario("edit-hover", async () => {
		for (let step = 0; step < 40; step++) {
			await tab.page.mouse.move(300 + step * 20, 300 + (step % 5) * 40)
			await sleep(16)
		}
	})
	await scenario("edit-exit", () => clickByText(tab, "button", "Exit edit"), { network: true })
}
if (values.out) {
	writeFileSync(values.out, JSON.stringify(results, null, 2))
}
console.log(JSON.stringify(results, null, 2))
await browser.close()
