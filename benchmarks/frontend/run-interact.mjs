/**
 * Interaction scenarios on the 47-panel dashboard: idle, scroll, chart hover, window resize, time range change,
 * edit mode, panel editor, and SPA navigation across pages. N runs, each in a fresh browser context.
 * Usage: node run-interact.mjs --profile desktop|mobile|slow [--runs 3] [--steps idle,scroll,hover,resize,range,edit,nav]
 *        [--trace] [--gpu software|hardware] [--tag=-name] [--react] [--base https://...]
 * --trace writes one Chrome trace per step (gpu, cc, viz, devtools.timeline) and adds its analysis to the result.
 */
import { parseArgs } from "node:util"
import { HEAVY_DATA_PANELS, OUT_DIR, PATHS, PROFILES } from "./lib/config.mjs"
import { Tab, launchBrowser, sessionCookies, sleep } from "./lib/browser.mjs"
import { clickByText, clickSelector, ensureDir, measureAction, processCpu, waitRenderQuiet } from "./lib/interact.mjs"
import { saveJson } from "./lib/load.mjs"
import { summarizeRuns } from "./lib/stats.mjs"

const { values } = parseArgs({
	options: {
		profile: { type: "string", default: "desktop" },
		runs: { type: "string", default: "3" },
		steps: { type: "string", default: "idle,scroll,hover,resize,range,edit,nav" },
		trace: { type: "boolean", default: false },
		react: { type: "boolean", default: false },
		gpu: { type: "string", default: "software" },
		tag: { type: "string", default: "" },
	},
})
const profile = PROFILES[values.profile]
const steps = values.steps.split(",")
const cookieJar = await sessionCookies()
const browser = await launchBrowser({ gpu: values.gpu })
const browserCdp = await browser.target().createCDPSession()
const gpuInfo = await browserCdp.send("SystemInfo.getInfo")
saveJson(`summary/gpu-${values.gpu}.json`, { featureStatus: gpuInfo.gpu.featureStatus, devices: gpuInfo.gpu.devices, glRenderer: gpuInfo.gpu.auxAttributes?.glRenderer, glVersion: gpuInfo.gpu.auxAttributes?.glVersion, version: await browser.version() })
ensureDir("traces")

const scrollContainer = async (tab) =>
	tab.page.evaluate(() => {
		const candidates = [...document.querySelectorAll("*")].filter((element) => ["auto", "scroll"].includes(getComputedStyle(element).overflowY) && element.scrollHeight > element.clientHeight + 100)
		const best = candidates.sort((a, b) => b.scrollHeight - b.clientHeight - (a.scrollHeight - a.clientHeight))[0]
		best.setAttribute("data-bench-scroll", "1")
		const rect = best.getBoundingClientRect()
		return { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2, scrollable: best.scrollHeight - best.clientHeight, height: best.clientHeight }
	})

async function scrollStep(tab, tracePath) {
	const container = await scrollContainer(tab)
	return measureAction(tab, browserCdp, "scroll", async () => {
		const gesture = profile.mobile ? "touch" : "mouse"
		for (let pass = 0; pass < 2; pass++) {
			let remaining = container.scrollable
			while (remaining > 0) {
				const distance = Math.min(remaining, 1200)
				await tab.cdp.send("Input.synthesizeScrollGesture", { x: container.x, y: container.y, yDistance: -distance, speed: 1800, gestureSourceType: gesture })
				remaining -= distance
			}
			remaining = container.scrollable
			while (remaining > 0) {
				const distance = Math.min(remaining, 1200)
				await tab.cdp.send("Input.synthesizeScrollGesture", { x: container.x, y: container.y, yDistance: distance, speed: 1800, gestureSourceType: gesture })
				remaining -= distance
			}
		}
		return { scrollablePx: container.scrollable, passes: 2 }
	}, { tracePath })
}

async function hoverStep(tab, tracePath) {
	await tab.page.evaluate(() => document.querySelector("[data-bench-scroll]")?.scrollTo(0, 0))
	return measureAction(tab, browserCdp, "hover", async () => {
		const chartCount = await tab.page.evaluate(() => document.querySelectorAll("div.overflow-hidden > div.absolute.inset-0").length)
		let moves = 0
		for (let index = 0; index < Math.min(chartCount, 14); index++) {
			const rect = await tab.page.evaluate(async (chartIndex) => {
				const container = document.querySelectorAll("div.overflow-hidden > div.absolute.inset-0")[chartIndex]
				container.scrollIntoView({ block: "center" })
				for (let waited = 0; waited < 3000 && !container.querySelector("canvas"); waited += 50) {
					await new Promise((resolve) => setTimeout(resolve, 50))
				}
				const box = container.getBoundingClientRect()
				return { x: box.x, y: box.y, width: box.width, height: box.height }
			}, index)
			await sleep(120)
			for (let step = 0; step < 36; step++) {
				await tab.page.mouse.move(rect.x + 8 + ((rect.width - 16) * step) / 35, rect.y + rect.height * (0.3 + 0.4 * ((step % 7) / 6)))
				moves++
				await sleep(16)
			}
		}
		return { charts: Math.min(chartCount, 14), moves }
	}, { tracePath, activeFrames: false })
}

async function resizeStep(tab, tracePath) {
	const widths = [1440, 1200, 1000, 800, 600, 390, 600, 800, 1000, 1200, 1440]
	const stepSettle = []
	const result = await measureAction(tab, browserCdp, "resize", async () => {
		for (const width of widths) {
			const before = await tab.page.evaluate(() => performance.now())
			await tab.cdp.send("Emulation.setDeviceMetricsOverride", { width, height: 900, deviceScaleFactor: profile.deviceScaleFactor, mobile: false })
			await sleep(120)
			const last = await waitRenderQuiet(tab, 250)
			stepSettle.push({ width, settleMs: Math.max(0, last - before) })
		}
		return { widths }
	}, { tracePath })
	await tab.cdp.send("Emulation.setDeviceMetricsOverride", { width: profile.width, height: profile.height, deviceScaleFactor: profile.deviceScaleFactor, mobile: profile.mobile })
	await waitRenderQuiet(tab)
	result.stepSettle = stepSettle
	result.stepSettleMedianMs = stepSettle.map((entry) => entry.settleMs).sort((a, b) => a - b)[Math.floor(stepSettle.length / 2)]
	result.stepSettleMaxMs = Math.max(...stepSettle.map((entry) => entry.settleMs))
	return result
}

async function rangeStep(tab, label, tracePath) {
	return measureAction(tab, browserCdp, `range:${label}`, async () => {
		await clickSelector(tab, '[aria-label="Choose time range"]')
		await sleep(250)
		await clickByText(tab, "button, [role=button], [role=option], li", label)
	}, { withNetwork: true, tracePath })
}

async function editSteps(tab, results) {
	results.push(await measureAction(tab, browserCdp, "edit-enter", async () => clickByText(tab, "button", "Edit"), { withNetwork: true }))
	results.push(await measureAction(tab, browserCdp, "panel-editor-open", async () => {
		await tab.page.evaluate(() => document.querySelector("[data-bench-scroll]")?.scrollTo(0, 0))
		const actions = await tab.page.$$('[aria-label="Panel actions"]')
		await actions[8].click()
		await sleep(250)
		await clickByText(tab, "[role=menuitem]", "Edit")
		await tab.page.waitForSelector("[role=dialog]", { timeout: 20000 })
	}, { withNetwork: true }))
	await tab.page.keyboard.press("Escape")
	await waitRenderQuiet(tab)
	results.push(await measureAction(tab, browserCdp, "edit-exit", async () => clickByText(tab, "button", "Exit edit"), { withNetwork: true }))
}

async function navSteps(tab, results) {
	const link = (text, exact = true) => measureAction(tab, browserCdp, `nav:${text}`, () => clickByText(tab, "a", text, { exact }), { withNetwork: true })
	results.push(await link("Overview"))
	results.push(await link("Metrics"))
	await tab.page.evaluate(() => document.querySelector("a[href*='/metrics/']")?.setAttribute("data-bench-first-metric", "1"))
	results.push(await measureAction(tab, browserCdp, "nav:metric-detail", () => clickSelector(tab, "[data-bench-first-metric]"), { withNetwork: true }))
	results.push(await link("Settings"))
	results.push(await link("Projects"))
	results.push(await link("Heavy refresh 10s", false))
	results.push(await link("Heavy", true))
	results.push(await link("Small 1"))
}

const perRun = []
for (let run = 1; run <= Number(values.runs); run++) {
	const context = await browser.createBrowserContext()
	const tab = await Tab.open(context, profile, { cookieJar, react: values.react })
	const results = []
	await tab.goto(PATHS.dashboard)
	await tab.settle({ expectFooters: HEAVY_DATA_PANELS, quietMs: profile.network ? 1500 : 800 })
	await sleep(1500)
	const tracePath = (name) => (values.trace ? `${OUT_DIR}/traces/${values.profile}${values.tag}-${gpuTag()}-${name}-${run}.json` : undefined)
	function gpuTag() {
		return values.gpu
	}
	for (const step of steps) {
		try {
			if (step === "idle") {
				results.push(await measureAction(tab, browserCdp, "idle-10s", () => sleep(10000), { tracePath: tracePath("idle") }))
			} else if (step === "scroll") {
				results.push(await scrollStep(tab, tracePath("scroll")))
			} else if (step === "hover") {
				results.push(await hoverStep(tab, tracePath("hover")))
			} else if (step === "resize") {
				results.push(await resizeStep(tab, tracePath("resize")))
			} else if (step === "range") {
				results.push(await rangeStep(tab, "Last 7 days", tracePath("range")))
				results.push(await rangeStep(tab, "Last 24 hours"))
			} else if (step === "edit") {
				if (profile.mobile) {
					results.push({ name: "edit", skipped: "edit mode is hidden below 768px" })
				} else {
					await editSteps(tab, results)
				}
			} else if (step === "nav") {
				await navSteps(tab, results)
			}
		} catch (error) {
			results.push({ name: step, error: String(error).slice(0, 300) })
			console.error(`run ${run} step ${step} failed: ${error}`)
		}
		const last = results.at(-1)
		console.error(`${values.profile} run ${run} ${last?.name}: settle=${last?.settleMs?.toFixed?.(0)} fps=${last?.fps?.toFixed?.(1)} long=${last?.longTaskCount} cpu=${last?.cpuRendererPct?.toFixed?.(0)}`)
	}
	if (values.react) {
		const renders = await tab.page.evaluate(() => ({ commits: window.__bench.reactCommits, renders: window.__bench.renders }))
		saveJson(`raw/react/${values.profile}${values.tag}-${run}.json`, renders)
	}
	perRun.push(results)
	saveJson(`raw/interact/${values.profile}${values.tag}-${values.gpu}-run${run}.json`, results)
	await tab.screenshotIfNeeded?.()
	await context.close()
}
const byName = new Map()
for (const results of perRun) {
	for (const result of results) {
		byName.set(result.name, [...(byName.get(result.name) ?? []), result])
	}
}
const summary = {}
for (const [name, entries] of byName) {
	const numeric = entries.filter((entry) => !entry.error && !entry.skipped).map(({ actionResult, trace, _network, stepSettle, ...rest }) => rest)
	summary[name] = numeric.length ? summarizeRuns(numeric) : entries[0]
}
saveJson(`summary/interact-${values.profile}${values.tag}-${values.gpu}${values.trace ? "-trace" : ""}.json`, { profile: values.profile, gpu: values.gpu, runs: perRun.length, summary })
await browser.close()
