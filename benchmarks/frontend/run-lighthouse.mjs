/**
 * Lighthouse cross-check (performance category) for the login page and the 47-panel dashboard.
 * Presets: desktop; mobile (Lighthouse default, simulated slow 4G 1.6 Mbps/150 ms RTT, 4x CPU); slow (400 kbps, 400 ms RTT, 6x CPU).
 * Usage: node run-lighthouse.mjs [--runs 3] [--pages login,dashboard] [--presets desktop,mobile,slow]
 */
import { spawnSync } from "node:child_process"
import { mkdirSync, readFileSync, writeFileSync } from "node:fs"
import { parseArgs } from "node:util"
import { fileURLToPath } from "node:url"
import { BASE_URL, CHROMIUM, OUT_DIR, PATHS } from "./lib/config.mjs"
import { sessionCookies } from "./lib/browser.mjs"
import { summarize } from "./lib/stats.mjs"

const { values } = parseArgs({ options: { runs: { type: "string", default: "3" }, pages: { type: "string", default: "login,dashboard" }, presets: { type: "string", default: "desktop,mobile,slow" } } })
const cookies = await sessionCookies()
const cookieHeader = cookies.map((cookie) => `${cookie.name}=${cookie.value}`).join("; ")
const cli = fileURLToPath(new URL("./node_modules/lighthouse/cli/index.js", import.meta.url))
mkdirSync(`${OUT_DIR}/lighthouse`, { recursive: true })
const audits = ["first-contentful-paint", "largest-contentful-paint", "total-blocking-time", "cumulative-layout-shift", "speed-index", "interactive", "server-response-time", "total-byte-weight", "unused-javascript", "unused-css-rules", "render-blocking-resources", "uses-text-compression", "uses-long-cache-ttl", "dom-size", "mainthread-work-breakdown", "bootup-time", "network-requests", "legacy-javascript", "unminified-javascript"]
const summary = {}
for (const page of values.pages.split(",")) {
	for (const preset of values.presets.split(",")) {
		const runs = []
		for (let run = 1; run <= Number(values.runs); run++) {
			const output = `${OUT_DIR}/lighthouse/${page}-${preset}-${run}.json`
			const args = [cli, BASE_URL + PATHS[page], `--chrome-path=${CHROMIUM}`, "--chrome-flags=--headless=new --no-sandbox --ignore-certificate-errors", "--only-categories=performance", "--output=json", `--output-path=${output}`, "--quiet", "--disable-storage-reset"]
			if (page !== "login") {
				args.push(`--extra-headers=${JSON.stringify({ Cookie: cookieHeader })}`)
			}
			if (preset === "desktop") {
				args.push("--preset=desktop")
			} else if (preset === "slow") {
				args.push("--throttling.rttMs=400", "--throttling.throughputKbps=400", "--throttling.cpuSlowdownMultiplier=6")
			}
			const result = spawnSync("node", args, { encoding: "utf8", timeout: 300000 })
			if (result.status !== 0) {
				console.error(`lighthouse ${page} ${preset} ${run} failed: ${result.stderr.slice(0, 300)}`)
				continue
			}
			const report = JSON.parse(readFileSync(output, "utf8"))
			const row = { score: report.categories.performance.score * 100 }
			for (const id of audits) {
				if (report.audits[id]?.numericValue != null) {
					row[id] = report.audits[id].numericValue
				}
			}
			row.lcpElement = report.audits["largest-contentful-paint-element"]?.details?.items?.[0]?.items?.[0]?.node?.snippet
			runs.push(row)
			console.error(`${page} ${preset} ${run}: score ${row.score} lcp ${row["largest-contentful-paint"]?.toFixed(0)} tbt ${row["total-blocking-time"]?.toFixed(0)}`)
		}
		const keys = Object.keys(runs[0] ?? {}).filter((key) => typeof runs[0][key] === "number")
		summary[`${page}/${preset}`] = Object.fromEntries(keys.map((key) => [key, summarize(runs.map((row) => row[key]))]))
		writeFileSync(`${OUT_DIR}/lighthouse/summary.json`, JSON.stringify(summary, null, 1))
	}
}
