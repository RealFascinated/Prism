/**
 * Pixel-level visual regression check for every chart panel type.
 *
 * capture: opens the Heavy dashboard (pinned absolute range) and the "Visual B" dashboard (legend variants,
 * stacked bars, pie layouts, short panels) at 1440x900 and 390x844, scrolls so every chart mounts, then saves
 * (1) a clip of each chart box, (2) viewport screenshots down the page, (3) viewport screenshots with a tooltip
 * open at fixed pointer positions (mouse hover on desktop, a CDP touch tap on mobile). Panel footers carry
 * timings and "updated" times, so they are hidden before every shot.
 * diff: compares two capture directories pixel by pixel (decoded in Chromium, no dependencies) and reports
 * per-file changed pixel counts with the changed bounding box; exits 1 when anything differs.
 *
 * Usage: BENCH_BASE_URL=https://127.0.0.1:4511 node chart-visual-diff.mjs capture <outDir> [--profiles desktop,mobile]
 *        node chart-visual-diff.mjs diff <baselineDir> <afterDir> [--report report.md]
 * The dashboard ids come from lib/ids.json (heavyId) and the VISUAL_ID env (the "Visual B" dashboard).
 */
import { mkdirSync, readdirSync, readFileSync, writeFileSync } from "node:fs"
import { parseArgs } from "node:util"
import { PATHS, PROFILES } from "./lib/config.mjs"
import { Tab, launchBrowser, sessionCookies, sleep } from "./lib/browser.mjs"
import { waitRenderQuiet } from "./lib/interact.mjs"

const pinnedRange = "from=2026-11-20T00%3A00%3A00Z&to=2026-12-10T12%3A00%3A00Z"
const dashboards = {
	heavy: `${PATHS.dashboard}?${pinnedRange}`,
	visual: `/bench/bench-large/dashboards/${process.env.VISUAL_ID ?? "01a263ce-6f52-7182-bfd6-692add85315a"}`,
}
const tooltipPositions = [
	{ x: 0.5, y: 0.45 },
	{ x: 0.2, y: 0.7 },
]

const [command, ...rest] = process.argv.slice(2)

if (command === "capture") {
	await capture(rest)
} else if (command === "diff") {
	await diff(rest)
} else {
	console.error("usage: capture <outDir> | diff <baselineDir> <afterDir>")
	process.exit(2)
}

async function capture(args) {
	const { values, positionals } = parseArgs({
		args,
		allowPositionals: true,
		options: { profiles: { type: "string", default: "desktop,mobile" } },
	})
	const outDir = positionals[0]
	const cookieJar = await sessionCookies()
	const browser = await launchBrowser()
	for (const profileName of values.profiles.split(",")) {
		const profile = { ...PROFILES[profileName], cpu: 1, network: null }
		for (const [dashboardName, path] of Object.entries(dashboards)) {
			const directory = `${outDir}/${profileName}-${dashboardName}`
			mkdirSync(directory, { recursive: true })
			const context = await browser.createBrowserContext()
			const tab = await Tab.open(context, profile, { cookieJar })
			await tab.goto(path)
			await tab.settle({ quietMs: 800 })
			await tab.page.addStyleTag({ content: "div.tabular-nums{visibility:hidden !important}" })
			await mountEveryChart(tab)
			await rebuildEveryChart(tab)
			await shootCharts(tab, directory)
			await shootViewports(tab, directory)
			await shootTooltips(tab, directory, profile)
			await context.close()
			console.error(`captured ${profileName}-${dashboardName}`)
		}
	}
	await browser.close()
}

/** Scrolls the page top to bottom so lazily mounted charts exist, then back to the top. */
async function mountEveryChart(tab) {
	const scrollable = await tab.page.evaluate(() => {
		const candidates = [...document.querySelectorAll("*")].filter(
			(element) => ["auto", "scroll"].includes(getComputedStyle(element).overflowY) && element.scrollHeight > element.clientHeight + 100
		)
		const best = candidates.sort((first, second) => second.scrollHeight - second.clientHeight - (first.scrollHeight - first.clientHeight))[0]
		best.setAttribute("data-bench-scroll", "1")
		return best.scrollHeight
	})
	for (let position = 0; position < scrollable; position += 300) {
		await tab.page.evaluate((top) => document.querySelector("[data-bench-scroll]").scrollTo(0, top), position)
		await sleep(150)
	}
	await waitRenderQuiet(tab, 500)
	await tab.page.evaluate(() => document.querySelector("[data-bench-scroll]").scrollTo(0, 0))
	await sleep(300)
	await waitRenderQuiet(tab, 500)
}

/**
 * Charts size their bars from the container width at the moment their option was set, so a chart created
 * before the grid settled keeps whatever width it saw. A style change on the root makes every chart rebuild its
 * option at its final size, so both builds are compared in the same settled state.
 */
async function rebuildEveryChart(tab) {
	await tab.page.evaluate(() => document.documentElement.style.setProperty("--bench-rebuild", String(Date.now())))
	await sleep(500)
	await waitRenderQuiet(tab, 500)
}

function chartBox(index) {
	return `(() => { const canvas = document.querySelectorAll("canvas")[${index}]; canvas.scrollIntoView({ block: "center" }); const box = canvas.parentElement.getBoundingClientRect(); return { x: box.x, y: box.y, width: box.width, height: box.height } })()`
}

async function shootCharts(tab, directory) {
	const count = await tab.page.evaluate(() => document.querySelectorAll("canvas").length)
	for (let index = 0; index < count; index++) {
		const box = await tab.page.evaluate(chartBox(index))
		await sleep(120)
		await waitRenderQuiet(tab, 150)
		await tab.page.screenshot({ path: `${directory}/chart-${String(index).padStart(2, "0")}.png`, clip: box })
	}
	writeFileSync(`${directory}/chart-count.txt`, String(count))
}

async function shootViewports(tab, directory) {
	const scrollable = await tab.page.evaluate(() => document.querySelector("[data-bench-scroll]").scrollHeight)
	const viewport = tab.profile.height
	let page = 0
	for (let position = 0; position < scrollable; position += viewport * 0.9) {
		await tab.page.evaluate((top) => document.querySelector("[data-bench-scroll]").scrollTo(0, top), position)
		await sleep(250)
		await waitRenderQuiet(tab, 300)
		await tab.page.screenshot({ path: `${directory}/view-${String(page++).padStart(2, "0")}.png` })
	}
}

async function shootTooltips(tab, directory, profile) {
	const count = await tab.page.evaluate(() => document.querySelectorAll("canvas").length)
	for (let index = 0; index < count; index++) {
		console.error(`tooltips chart ${index}/${count}`)
		for (const [positionIndex, position] of tooltipPositions.entries()) {
			const box = await tab.page.evaluate(chartBox(index))
			await sleep(120)
			const x = box.x + box.width * position.x
			const y = box.y + box.height * position.y
			if (profile.mobile) {
				await tab.cdp.send("Input.dispatchTouchEvent", { type: "touchStart", touchPoints: [{ x, y }] })
				await sleep(40)
				await tab.cdp.send("Input.dispatchTouchEvent", { type: "touchEnd", touchPoints: [] })
			} else {
				await tab.page.mouse.move(x - 3, y - 3)
				await tab.page.mouse.move(x, y, { steps: 3 })
			}
			await sleep(350)
			await tab.page.screenshot({ path: `${directory}/tip-${String(index).padStart(2, "0")}-${positionIndex}.png` })
			if (profile.mobile) {
				await tab.page.evaluate(() => document.body.dispatchEvent(new TouchEvent("touchstart", { bubbles: true, touches: [] })))
			} else {
				await tab.page.mouse.move(2, 2)
			}
			await sleep(150)
		}
	}
}

async function diff(args) {
	const { values, positionals } = parseArgs({ args, allowPositionals: true, options: { report: { type: "string" }, images: { type: "string" } } })
	const [baselineDir, afterDir] = positionals
	const browser = await launchBrowser()
	const page = await browser.newPage()
	const lines = []
	let differing = 0
	let compared = 0
	for (const group of readdirSync(baselineDir).sort()) {
		const files = readdirSync(`${baselineDir}/${group}`).filter((name) => name.endsWith(".png")).sort()
		let groupDiffering = 0
		const missing = []
		for (const file of files) {
			let afterBuffer
			try {
				afterBuffer = readFileSync(`${afterDir}/${group}/${file}`)
			} catch {
				missing.push(file)
				continue
			}
			const baselineBuffer = readFileSync(`${baselineDir}/${group}/${file}`)
			const result = await page.evaluate(comparePngs, baselineBuffer.toString("base64"), afterBuffer.toString("base64"))
			compared++
			if (values.images && result.overlay) {
				mkdirSync(`${values.images}/${group}`, { recursive: true })
				writeFileSync(`${values.images}/${group}/${file}`, Buffer.from(result.overlay, "base64"))
			}
			if (result.changed > 0 || result.sizeMismatch) {
				groupDiffering++
				differing++
				lines.push(`| ${group}/${file} | ${result.sizeMismatch ? "size differs" : `${result.changed} px`} | ${result.box ? result.box.join(", ") : ""} |`)
			}
		}
		const baselineCount = readFileSync(`${baselineDir}/${group}/chart-count.txt`, "utf8")
		let afterCount = "missing"
		try {
			afterCount = readFileSync(`${afterDir}/${group}/chart-count.txt`, "utf8")
		} catch {}
		console.error(`${group}: ${files.length} files, ${groupDiffering} differ, ${missing.length} missing, charts ${baselineCount} -> ${afterCount}`)
	}
	const header = `${differing === 0 ? "No pixel differences" : `${differing} of ${compared} screenshots differ`} (${compared} compared).\n`
	const table = differing ? `\n| file | changed | bbox x0, y0, x1, y1 |\n|---|---|---|\n${lines.join("\n")}\n` : ""
	const text = header + table
	console.log(text)
	if (values.report) {
		writeFileSync(values.report, text)
	}
	await browser.close()
	process.exit(differing === 0 ? 0 : 1)
}

/** Runs in the page: decodes both PNGs on a canvas and counts differing pixels plus their bounding box. */
async function comparePngs(baselineBase64, afterBase64) {
	const load = async (base64) => {
		const image = new Image()
		image.src = `data:image/png;base64,${base64}`
		await image.decode()
		const canvas = document.createElement("canvas")
		canvas.width = image.naturalWidth
		canvas.height = image.naturalHeight
		const context = canvas.getContext("2d", { willReadFrequently: true })
		context.drawImage(image, 0, 0)
		return context.getImageData(0, 0, canvas.width, canvas.height)
	}
	const [baseline, after] = await Promise.all([load(baselineBase64), load(afterBase64)])
	if (baseline.width !== after.width || baseline.height !== after.height) {
		return { sizeMismatch: true, changed: -1 }
	}
	let changed = 0
	let minX = Infinity
	let minY = Infinity
	let maxX = -1
	let maxY = -1
	for (let index = 0; index < baseline.data.length; index += 4) {
		if (
			baseline.data[index] !== after.data[index] ||
			baseline.data[index + 1] !== after.data[index + 1] ||
			baseline.data[index + 2] !== after.data[index + 2] ||
			baseline.data[index + 3] !== after.data[index + 3]
		) {
			changed++
			const pixel = index / 4
			const x = pixel % baseline.width
			const y = Math.floor(pixel / baseline.width)
			minX = Math.min(minX, x)
			minY = Math.min(minY, y)
			maxX = Math.max(maxX, x)
			maxY = Math.max(maxY, y)
		}
	}
	let overlay
	if (changed) {
		const canvas = document.createElement("canvas")
		canvas.width = after.width
		canvas.height = after.height
		const context = canvas.getContext("2d")
		const picture = context.createImageData(after.width, after.height)
		for (let index = 0; index < after.data.length; index += 4) {
			const different = baseline.data[index] !== after.data[index] || baseline.data[index + 1] !== after.data[index + 1] || baseline.data[index + 2] !== after.data[index + 2]
			picture.data[index] = different ? 255 : (after.data[index] + 510) / 3
			picture.data[index + 1] = different ? 0 : (after.data[index + 1] + 510) / 3
			picture.data[index + 2] = different ? 0 : (after.data[index + 2] + 510) / 3
			picture.data[index + 3] = 255
		}
		context.putImageData(picture, 0, 0)
		overlay = canvas.toDataURL("image/png").split(",")[1]
	}
	return { changed, box: changed ? [minX, minY, maxX, maxY] : null, overlay }
}
