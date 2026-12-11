/**
 * Pixel-exact visual regression check for the production frontend.
 *
 *   node visual-diff.mjs capture <directory>            screenshots every page at 1440x900 and 390x844
 *   node visual-diff.mjs compare <baseline> <candidate>  pixel diff of two capture directories, exits 1 on a difference
 *
 * Needs the bench stack (stack.sh) and the same env as the other scripts. Pages are viewport screenshots taken while scrolling the content container one screen at a time, once
 * the network is quiet and two consecutive frames are identical. Volatile text (the "updated HH:MM" stamp and query
 * durations in ms) is rewritten to a fixed value before the screenshot so only real layout or styling changes show.
 * Diff images (changed pixels in red) are written next to the candidate as `<name>.diff.png`.
 */
import { mkdirSync, readdirSync, readFileSync, writeFileSync } from "node:fs"
import { createHash } from "node:crypto"
import pixelmatch from "pixelmatch"
import { PNG } from "pngjs"
import { BASE_URL, PATHS } from "./lib/config.mjs"
import { launchBrowser, sessionCookies, sleep } from "./lib/browser.mjs"

const viewports = [
	{ name: "desktop", width: 1440, height: 900 },
	{ name: "mobile", width: 390, height: 844 },
]

/** Frozen browser clock, so relative ranges ("last 24 hours") resolve to the same instants in every capture. */
const frozenNow = Date.parse("2026-12-10T12:00:00Z")

/** Absolute range inside the seeded data, so server-rendered dashboards do not drift with the wall clock. */
const pinnedRange = "?from=2026-11-15T00:00:00Z&to=2026-12-09T00:00:00Z"

/** `VISUAL_ONLY=<regex>` limits a capture to matching `<viewport>-<page>` names. */
const selection = new RegExp(process.env.VISUAL_ONLY ?? "")

const pages = [
	{ name: "login", path: PATHS.login, auth: false },
	{ name: "projects", path: PATHS.projects },
	{ name: "overview", path: PATHS.overview + pinnedRange },
	{ name: "dashboard", path: PATHS.dashboard + pinnedRange, footers: 42 },
	{ name: "dashboard-small", path: PATHS.dashboardSmall + pinnedRange },
	{ name: "metrics", path: PATHS.metrics },
	{ name: "metric-detail", path: PATHS.metricDetail },
	{ name: "project-settings", path: PATHS.projectSettings },
	{ name: "org-settings", path: PATHS.orgSettings },
	{ name: "account", path: PATHS.account },
	{ name: "access-tokens", path: PATHS.accessTokens },
]

const volatilePatterns = [/\d{1,2}:\d{2}/, /^\s*UTC\s*$/, /^\s*updated\b/i, /\d\s?ms\b/, /^\s*ms\s*$/]

/** Rewrites every timestamp and duration to a fixed text, so the layout and the pixels stay comparable between captures. */
function maskVolatile(sources) {
	const patterns = sources.map((source) => new RegExp(source[0], source[1]))
	const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT)
	const nodes = []
	for (let node = walker.nextNode(); node; node = walker.nextNode()) {
		nodes.push(node)
	}
	let count = 0
	nodes.forEach((node, index) => {
		const text = node.textContent
		if (!text.trim() || !patterns.some((pattern) => pattern.test(text))) {
			return
		}
		if (/^\s*ms\s*$/.test(text) && index > 0) {
			nodes[index - 1].textContent = nodes[index - 1].textContent.replace(/\d+(\.\d+)?/g, "000")
		}
		node.textContent = text.replace(/\d+(\.\d+)?(?=\s?ms\b)/g, "000").replace(/\d{1,2}:\d{2}(:\d{2})?/g, "00:00")
		count++
	})
	return count
}

/** The element that scrolls the page content: the document or the largest overflow container. */
function findScroller() {
	const candidates = [document.scrollingElement, ...document.body.querySelectorAll("*")]
	let best = null
	for (const element of candidates) {
		const overflow = element === document.scrollingElement ? "auto" : getComputedStyle(element).overflowY
		if ((overflow === "auto" || overflow === "scroll") && element.scrollHeight > element.clientHeight + 1) {
			if (!best || element.scrollHeight > best.scrollHeight) {
				best = element
			}
		}
	}
	if (best) {
		best.dataset.visualScroller = ""
	}
	return best ? { height: best.scrollHeight, step: best.clientHeight } : { height: innerHeight, step: innerHeight }
}

async function stableViewport(page) {
	let previous = ""
	for (let attempt = 0; attempt < 20; attempt++) {
		const image = await page.screenshot({ type: "png" })
		const hash = createHash("sha1").update(image).digest("hex")
		if (hash === previous) {
			return image
		}
		previous = hash
		await sleep(600)
	}
	throw new Error("viewport never became visually stable")
}

async function capture(directory) {
	mkdirSync(directory, { recursive: true })
	const browser = await launchBrowser()
	const cookies = await sessionCookies()
	try {
		for (const viewport of viewports) {
			for (const target of pages) {
				if (!selection.test(`${viewport.name}-${target.name}`)) {
					continue
				}
				const context = await browser.createBrowserContext()
				const page = await context.newPage()
				await page.setViewport({ width: viewport.width, height: viewport.height, deviceScaleFactor: 1 })
				await page.evaluateOnNewDocument((now) => {
					const RealDate = Date
					class FrozenDate extends RealDate {
						constructor(...args) {
							if (args.length === 0) {
								super(now)
							} else {
								super(...args)
							}
						}
						static now() {
							return now
						}
					}
					window.Date = FrozenDate
				}, frozenNow)
				if (target.auth !== false) {
					await page.setCookie(...cookies)
				}
				await page.goto(BASE_URL + target.path, { waitUntil: "networkidle0", timeout: 120000 })
				if (target.footers) {
					await page.waitForFunction((count) => document.querySelectorAll("div.tabular-nums").length >= count, { timeout: 120000 }, target.footers)
				}
				await page.addStyleTag({ content: "*,*::before,*::after{caret-color:transparent!important}" })
				await sleep(1500)
				const scroller = await page.evaluate(findScroller)
				const steps = Math.min(Math.ceil(scroller.height / scroller.step), 40)
				let masked = 0
				for (let step = 0; step < steps; step++) {
					await page.evaluate((top) => {
						const element = document.querySelector("[data-visual-scroller]") ?? document.scrollingElement
						element.scrollTo(0, top)
					}, step * scroller.step)
					await sleep(700)
					masked += await page.evaluate(maskVolatile, volatilePatterns.map((pattern) => [pattern.source, pattern.flags]))
					const image = await stableViewport(page)
					writeFileSync(`${directory}/${viewport.name}-${target.name}-${String(step).padStart(2, "0")}.png`, image)
				}
				console.log(`${viewport.name}-${target.name}: ${steps} screens, ${masked} masked`)
				await context.close()
			}
		}
	} finally {
		await browser.close()
	}
}

function compare(baselineDirectory, candidateDirectory) {
	const names = readdirSync(baselineDirectory).filter((name) => name.endsWith(".png") && !name.endsWith(".diff.png"))
	let failures = 0
	for (const name of names) {
		const baseline = PNG.sync.read(readFileSync(`${baselineDirectory}/${name}`))
		let candidate
		try {
			candidate = PNG.sync.read(readFileSync(`${candidateDirectory}/${name}`))
		} catch {
			console.log(`FAIL ${name}: missing in candidate`)
			failures++
			continue
		}
		if (baseline.width !== candidate.width || baseline.height !== candidate.height) {
			console.log(`FAIL ${name}: size ${baseline.width}x${baseline.height} vs ${candidate.width}x${candidate.height}`)
			failures++
			continue
		}
		const diff = new PNG({ width: baseline.width, height: baseline.height })
		const changed = pixelmatch(baseline.data, candidate.data, diff.data, baseline.width, baseline.height, { threshold: 0 })
		if (changed > 0) {
			writeFileSync(`${candidateDirectory}/${name.replace(/\.png$/, ".diff.png")}`, PNG.sync.write(diff))
			console.log(`FAIL ${name}: ${changed} pixels differ`)
			failures++
		} else {
			console.log(`ok   ${name}`)
		}
	}
	console.log(failures === 0 ? `all ${names.length} screenshots identical` : `${failures} of ${names.length} differ`)
	process.exit(failures === 0 ? 0 : 1)
}

const [mode, first, second] = process.argv.slice(2)
if (mode === "capture" && first) {
	await capture(first)
} else if (mode === "compare" && first && second) {
	compare(first, second)
} else {
	console.error("usage: visual-diff.mjs capture <directory> | compare <baseline> <candidate>")
	process.exit(2)
}
