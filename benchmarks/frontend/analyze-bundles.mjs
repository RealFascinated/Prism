/**
 * Static bundle analysis of the production build: per-file raw/gzip/brotli size, and per-package composition of the
 * biggest chunks from the source maps of the `map` variant (variant.sh map). Writes bundles.json to the output dir.
 * Usage: node analyze-bundles.mjs [client assets dir] [map variant assets dir]
 */
import { readdirSync, readFileSync, writeFileSync } from "node:fs"
import zlib from "node:zlib"
import { SourceMapConsumer } from "source-map"
import { OUT_DIR } from "./lib/config.mjs"

const assets = process.argv[2] ?? new URL("../../frontend/dist/client/assets", import.meta.url).pathname
const mapAssets = process.argv[3] ?? "/mnt/data/liam/claude/temp/bench-fe/app-map/dist/client/assets"
const files = readdirSync(assets).filter((name) => /\.(js|css|woff2?)$/.test(name))
const rows = files.map((name) => {
	const buffer = readFileSync(`${assets}/${name}`)
	return { name, raw: buffer.length, gzip: zlib.gzipSync(buffer, { level: 9 }).length, brotli: zlib.brotliCompressSync(buffer).length }
})
const totals = (filter) => rows.filter(filter).reduce((sum, row) => ({ raw: sum.raw + row.raw, gzip: sum.gzip + row.gzip, brotli: sum.brotli + row.brotli }), { raw: 0, gzip: 0, brotli: 0 })

const composition = {}
const biggest = rows.filter((row) => row.name.endsWith(".js")).sort((a, b) => b.raw - a.raw).slice(0, 8)
for (const row of biggest) {
	const mapName = readdirSync(mapAssets).find((name) => name.endsWith(".js") && name.split("-").slice(0, -1).join("-") === row.name.split("-").slice(0, -1).join("-"))
	if (!mapName) continue
	const code = readFileSync(`${mapAssets}/${mapName}`, "utf8")
	const consumer = await new SourceMapConsumer(JSON.parse(readFileSync(`${mapAssets}/${mapName}.map`, "utf8")))
	const lines = code.split("\n")
	const bytesBySource = new Map()
	let lastSource = null
	let lastLine = 0
	let lastColumn = 0
	const mappings = []
	consumer.eachMapping((mapping) => mappings.push(mapping))
	mappings.sort((a, b) => a.generatedLine - b.generatedLine || a.generatedColumn - b.generatedColumn)
	for (let index = 0; index < mappings.length; index++) {
		const mapping = mappings[index]
		const next = mappings[index + 1]
		const length = next && next.generatedLine === mapping.generatedLine ? next.generatedColumn - mapping.generatedColumn : (lines[mapping.generatedLine - 1]?.length ?? 0) - mapping.generatedColumn + 1
		const source = mapping.source ?? "(unmapped)"
		const match = source.match(/node_modules\/(?:\.bun\/[^/]+\/node_modules\/)?((?:@[^/]+\/)?[^/]+)/)
		const group = match ? `pkg:${match[1]}` : source.replace(/^(\.\.\/)+/, "")
		bytesBySource.set(group, (bytesBySource.get(group) ?? 0) + Math.max(0, length))
	}
	consumer.destroy()
	composition[row.name] = { raw: row.raw, top: [...bytesBySource.entries()].sort((a, b) => b[1] - a[1]).slice(0, 14).map(([name, bytes]) => ({ name, bytes })) }
}
const echartsModules = new Set()
for (const row of biggest) {
	const mapName = readdirSync(mapAssets).find((name) => name.endsWith(".js.map") && name.startsWith(row.name.split("-")[0] + "-") && !name.includes("css"))
	if (!mapName) continue
	for (const source of JSON.parse(readFileSync(`${mapAssets}/${mapName}`, "utf8")).sources) {
		const match = source.match(/node_modules\/echarts\/(lib\/[^/]+\/[^/]+)/)
		if (match) echartsModules.add(match[1].split("/").slice(0, 3).join("/"))
	}
}
const result = { totals: { all: totals(() => true), js: totals((row) => row.name.endsWith(".js")), css: totals((row) => row.name.endsWith(".css")), fonts: totals((row) => /woff/.test(row.name)) }, files: rows.sort((a, b) => b.raw - a.raw), composition, echartsModulesSample: [...echartsModules].slice(0, 60), echartsModuleCount: echartsModules.size }
writeFileSync(`${OUT_DIR}/bundles.json`, JSON.stringify(result, null, 1))
console.log(JSON.stringify(result.totals), `files=${rows.length}`)
for (const [name, entry] of Object.entries(composition)) {
	console.log(name, entry.raw, entry.top.slice(0, 5).map((item) => `${item.name}:${item.bytes}`).join(" "))
}
