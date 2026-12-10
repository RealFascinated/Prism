/**
 * Deep dives on a single cold dashboard load: Chrome trace (main thread split, GPU process time, frames),
 * V8 CPU profile resolved through source maps (use BENCH_BASE_URL=https://127.0.0.1:4444, the `map` variant),
 * and JS/CSS coverage (unused bytes). Usage: node run-deep.mjs --profile desktop --kind trace|cpu|coverage --pages dashboard,login
 */
import { parseArgs } from "node:util"
import { HEAVY_DATA_PANELS, OUT_DIR, PATHS, PROFILES } from "./lib/config.mjs"
import { launchBrowser, sessionCookies } from "./lib/browser.mjs"
import { analyzeTrace } from "./lib/analyze.mjs"
import { loadOnce, saveJson } from "./lib/load.mjs"
import { ensureDir } from "./lib/interact.mjs"

const { values } = parseArgs({ options: { profile: { type: "string", default: "desktop" }, kind: { type: "string", default: "trace" }, pages: { type: "string", default: "dashboard" }, gpu: { type: "string", default: "software" }, runs: { type: "string", default: "1" } } })
const profile = PROFILES[values.profile]
const cookieJar = await sessionCookies()
const browser = await launchBrowser({ gpu: values.gpu })
ensureDir("traces")
const assetsDirectory = process.env.MAP_ASSETS ?? "/mnt/data/liam/claude/temp/bench-fe/app-map/dist/client/assets"
for (const page of values.pages.split(",")) {
	for (let run = 1; run <= Number(values.runs); run++) {
		const context = await browser.createBrowserContext()
		const expectFooters = page === "dashboard" ? HEAVY_DATA_PANELS : 0
		const options = { cookieJar: page === "login" ? undefined : cookieJar, expectFooters, label: page, tailMs: 3000, assetsDirectory }
		if (values.kind === "trace") {
			options.tracePath = `${OUT_DIR}/traces/load-${values.profile}-${values.gpu}-${page}-${run}.json`
		} else if (values.kind === "cpu") {
			options.cpuProfile = true
		} else if (values.kind === "coverage") {
			options.coverage = true
		}
		const { result, detail } = await loadOnce(context, profile, PATHS[page], options)
		if (values.kind === "trace") {
			detail.trace = analyzeTrace(options.tracePath)
		}
		saveJson(`raw/deep/${values.kind}-${values.profile}-${values.gpu}-${page}-${run}.json`, { result, detail })
		console.error(`${values.kind} ${values.profile} ${page}: ok`)
		await context.close()
	}
}
await browser.close()
