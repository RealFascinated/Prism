/**
 * Visual regression check of the Heavy dashboard: captures viewport screenshots of every dashboard state at a
 * profile's viewport and compares two capture directories pixel by pixel.
 *
 *   node dashboard-visual-diff.mjs capture --out DIR [--base https://127.0.0.1:4521] [--profile desktop|mobile]
 *   node dashboard-visual-diff.mjs diff --baseline DIR --after DIR [--report FILE]
 *
 * States: view (scrolled in slices), edit mode, panel editor open, first row collapsed and expanded again, range
 * change mid-fetch (API queries delayed so the updating state is on screen). Volatile text (panel footers with
 * timings and ages) is made transparent and animations are disabled, so identical pages produce identical pixels.
 * The range is a fixed day-aligned window so data does not move between captures.
 */
import { execFileSync } from "node:child_process"
import { mkdirSync, readdirSync, writeFileSync } from "node:fs"
import { parseArgs } from "node:util"
import { HEAVY_DATA_PANELS, IDS, ORG_SLUG, PROFILES, PROJECT_SLUG } from "./lib/config.mjs"
import { Tab, launchBrowser, sessionCookies, sleep } from "./lib/browser.mjs"
import { clickByText, clickSelector, waitRenderQuiet } from "./lib/interact.mjs"

const { positionals, values } = parseArgs({
	allowPositionals: true,
	options: {
		out: { type: "string" },
		base: { type: "string", default: process.env.BENCH_BASE_URL ?? "https://127.0.0.1:4443" },
		profile: { type: "string", default: "desktop" },
		baseline: { type: "string" },
		after: { type: "string" },
		report: { type: "string" },
	},
})

const stableRange = "from=now-20d%2Fd&to=now-1d%2Fd"
const maskStyle = `
	*, *::before, *::after { animation: none !important; transition: none !important; caret-color: transparent !important; }
	div.tabular-nums { color: transparent !important; }
`

async function capture() {
	const profile = PROFILES[values.profile]
	mkdirSync(values.out, { recursive: true })
	const shot = async (tab, name) => {
		await waitRenderQuiet(tab, 700)
		await tab.page.screenshot({ path: `${values.out}/${values.profile}-${name}.png` })
	}
	const scrollTo = (tab, top) =>
		tab.page.evaluate((offset) => {
			const container = document.querySelector("[data-bench-scroll]")
			container.scrollTo(0, offset)
		}, top)
	const markScrollContainer = (tab) =>
		tab.page.evaluate(() => {
			const candidates = [...document.querySelectorAll("*")].filter(
				(element) => ["auto", "scroll"].includes(getComputedStyle(element).overflowY) && element.scrollHeight > element.clientHeight + 100
			)
			const best = candidates.sort((a, b) => b.scrollHeight - b.clientHeight - (a.scrollHeight - a.clientHeight))[0]
			best.setAttribute("data-bench-scroll", "1")
			return { scrollable: best.scrollHeight - best.clientHeight, height: best.clientHeight }
		})
	const slices = async (tab, prefix, limit) => {
		const { scrollable, height } = await markScrollContainer(tab)
		const count = Math.min(limit, Math.ceil(scrollable / height) + 1)
		for (let index = 0; index < count; index++) {
			await scrollTo(tab, Math.min(index * (height - 40), scrollable))
			await shot(tab, `${prefix}-${String(index).padStart(2, "0")}`)
		}
		await scrollTo(tab, 0)
	}
	const gate = { holding: false, held: [] }
	const open = async (context, interceptApi = false) => {
		const tab = await Tab.open(context, profile, { cookieJar })
		await tab.page.evaluateOnNewDocument((css) => {
			document.addEventListener("DOMContentLoaded", () => {
				const style = document.createElement("style")
				style.textContent = css
				document.head.append(style)
			})
		}, maskStyle)
		if (interceptApi) {
			await tab.page.setRequestInterception(true)
			tab.page.on("request", (request) => {
				if (gate.holding && /\/api\/v1\/projects\/[^/]+\/query$/.test(request.url()) && request.method() === "POST") {
					gate.held.push(() => request.continue().catch(() => {}))
				} else {
					request.continue().catch(() => {})
				}
			})
		}
		await tab.goto(`/${ORG_SLUG}/${PROJECT_SLUG}/dashboards/${IDS.heavyId}?${stableRange}`)
		await tab.settle({ expectFooters: HEAVY_DATA_PANELS, quietMs: profile.network ? 1500 : 800 })
		await sleep(1200)
		return tab
	}

	const cookieJar = await sessionCookies()
	const browser = await launchBrowser()
	const context = await browser.createBrowserContext()
	const tab = await open(context)

	await slices(tab, "view", profile.mobile ? 14 : 8)

	await markScrollContainer(tab)
	await scrollTo(tab, 0)
	const rowToggle = 'button[aria-expanded="true"]:has(h2)'
	if (await tab.page.$(rowToggle)) {
		await clickSelector(tab, rowToggle)
		await waitRenderQuiet(tab, 700)
		await shot(tab, "row-collapsed")
		await clickSelector(tab, 'button[aria-expanded="false"]:has(h2)')
		await waitRenderQuiet(tab, 700)
		await shot(tab, "row-expanded")
	}

	if (!profile.mobile) {
		await clickByText(tab, "button", "Edit")
		await sleep(1500)
		await waitRenderQuiet(tab, 1000)
		await markScrollContainer(tab)
		await scrollTo(tab, 0)
		await slices(tab, "edit", 4)
		await tab.page.evaluate(() => document.querySelector("[data-bench-scroll]")?.scrollTo(0, 0))
		const actions = await tab.page.$$('[aria-label="Panel actions"]')
		await actions[8].click()
		await sleep(300)
		await shot(tab, "edit-menu-open")
		await clickByText(tab, "[role=menuitem]", "Edit")
		await tab.page.waitForSelector("[role=dialog]", { timeout: 20000 })
		await sleep(1500)
		await shot(tab, "panel-editor")
		await tab.page.keyboard.press("Escape")
		await sleep(500)
		await clickByText(tab, "button", "Exit edit")
		await sleep(1000)
	}
	await context.close()

	const loadingContext = await browser.createBrowserContext()
	const loadingTab = await open(loadingContext, true)
	gate.holding = true
	await clickSelector(loadingTab, '[aria-label="Choose time range"]')
	await sleep(300)
	await shot(loadingTab, "range-picker-open")
	await clickByText(loadingTab, "button, [role=button], [role=option], li", "Last 7 days")
	await sleep(1500)
	await markScrollContainer(loadingTab)
	await scrollTo(loadingTab, 0)
	await shot(loadingTab, "loading-mid-fetch")
	gate.holding = false
	gate.held.forEach((release) => release())
	await sleep(1000)
	await loadingContext.close()
	await browser.close()
}

function diff() {
	const rows = []
	for (const file of readdirSync(values.baseline).filter((name) => name.endsWith(".png")).sort()) {
		let other
		try {
			other = readdirSync(values.after).includes(file)
		} catch {
			other = false
		}
		if (!other) {
			rows.push({ file, status: "missing in after" })
			continue
		}
		const pair = [`${values.baseline}/${file}`, `${values.after}/${file}`]
		let differing = 0
		try {
			execFileSync("magick", ["compare", "-metric", "AE", "-fuzz", "0%", ...pair, `${values.after}/diff-${file}`], { stdio: ["ignore", "pipe", "pipe"] })
		} catch (error) {
			differing = Number(String(error.stderr).trim().split(/\s+/)[0]) || -1
		}
		let region = ""
		if (differing !== 0) {
			try {
				region = execFileSync("magick", [...pair, "-compose", "difference", "-composite", "-threshold", "0", "-format", "%@", "info:"]).toString()
			} catch {
				region = "?"
			}
		}
		rows.push({ file, differingPixels: differing, region })
	}
	const text = rows.map((row) => (row.status ? `${row.file}: ${row.status}` : `${row.file}: ${row.differingPixels} px${row.region ? ` (bbox ${row.region})` : ""}`)).join("\n")
	console.log(text)
	if (values.report) {
		writeFileSync(values.report, `${text}\n`)
	}
	process.exitCode = rows.some((row) => row.status || row.differingPixels !== 0) ? 1 : 0
}

if (positionals[0] === "capture") {
	await capture()
} else if (positionals[0] === "diff") {
	diff()
} else {
	console.error("usage: capture | diff")
	process.exit(2)
}
