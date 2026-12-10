/**
 * Page load scenarios: cold (empty cache) and warm (page loaded before in the same browser context), N runs each.
 * Usage: node run-load.mjs --profile desktop|mobile|slow --pages login,dashboard,... --runs 3 [--gpu software|hardware] [--tag name]
 */
import { parseArgs } from "node:util"
import { BASE_URL, HEAVY_DATA_PANELS, PATHS, PROFILES } from "./lib/config.mjs"
import { launchBrowser, sessionCookies } from "./lib/browser.mjs"
import { loadOnce, saveJson } from "./lib/load.mjs"
import { summarizeRuns } from "./lib/stats.mjs"

const { values } = parseArgs({ options: { profile: { type: "string", default: "desktop" }, pages: { type: "string", default: "login,dashboard" }, runs: { type: "string", default: "3" }, gpu: { type: "string", default: "software" }, tag: { type: "string", default: "" }, authed: { type: "boolean", default: true } } })
const profile = PROFILES[values.profile]
const runs = Number(values.runs)
const pages = values.pages.split(",")
const cookieJar = await sessionCookies()
const browser = await launchBrowser({ gpu: values.gpu })
const summary = {}
for (const page of pages) {
	const path = PATHS[page]
	const expectFooters = page === "dashboard" || page === "dashboardRefresh" ? HEAVY_DATA_PANELS : 0
	const cold = []
	const warm = []
	for (let run = 1; run <= runs; run++) {
		const context = await browser.createBrowserContext()
		const options = { cookieJar: page === "login" ? undefined : cookieJar, expectFooters, label: page, tailMs: 5600, screenshot: run === 1 ? `${values.profile}-${page}${values.tag}` : undefined }
		const first = await loadOnce(context, profile, path, options)
		const second = await loadOnce(context, profile, path, { ...options, screenshot: undefined })
		cold.push(first.result)
		warm.push(second.result)
		saveJson(`raw/load/${values.profile}${values.tag}/${page}-cold-${run}.json`, first)
		saveJson(`raw/load/${values.profile}${values.tag}/${page}-warm-${run}.json`, second)
		await context.close()
		console.error(`${values.profile} ${page} run ${run}: cold lcp=${first.result.lcpMs?.toFixed(0)} tbt=${first.result.tbtMs?.toFixed(0)} charts=${first.result.chartsMountedMs?.toFixed(0)} | warm lcp=${second.result.lcpMs?.toFixed(0)}`)
	}
	summary[page] = { cold: summarizeRuns(cold), warm: summarizeRuns(warm) }
}
saveJson(`summary/load-${values.profile}${values.tag}.json`, { profile: values.profile, base: BASE_URL, runs, gpu: values.gpu, summary })
await browser.close()
