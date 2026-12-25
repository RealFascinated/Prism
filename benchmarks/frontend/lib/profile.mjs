import { existsSync, readFileSync } from "node:fs"
import { SourceMapConsumer } from "source-map"

/** Resolves CPU profile self time to original source files through the source maps of the `map` variant build. */
export async function summarizeCpuProfile(profile, assetsDirectory, { topFunctions = 30 } = {}) {
	const nodesById = new Map(profile.nodes.map((node) => [node.id, node]))
	const selfUs = new Map()
	for (let index = 0; index < profile.samples.length; index++) {
		selfUs.set(profile.samples[index], (selfUs.get(profile.samples[index]) ?? 0) + (profile.timeDeltas[index] ?? 0))
	}
	const consumers = new Map()
	const consumerFor = async (url) => {
		const file = url.split("/").pop()?.split("?")[0]
		if (!file) {
			return null
		}
		if (!consumers.has(file)) {
			const mapPath = `${assetsDirectory}/${file}.map`
			consumers.set(file, existsSync(mapPath) ? await new SourceMapConsumer(JSON.parse(readFileSync(mapPath, "utf8"))) : null)
		}
		return consumers.get(file)
	}
	const byFile = new Map()
	const byFunction = new Map()
	const byBundle = new Map()
	let total = 0
	let idle = 0
	for (const [id, microseconds] of selfUs) {
		const node = nodesById.get(id)
		const frame = node.callFrame
		if (frame.functionName === "(idle)") {
			idle += microseconds
			continue
		}
		total += microseconds
		const bundle = frame.url ? frame.url.split("/").pop() : `(${frame.functionName || "native"})`
		byBundle.set(bundle, (byBundle.get(bundle) ?? 0) + microseconds)
		let source = bundle
		let name = frame.functionName || "(anonymous)"
		const consumer = frame.url ? await consumerFor(frame.url) : null
		if (consumer && frame.lineNumber >= 0) {
			const position = consumer.originalPositionFor({ line: frame.lineNumber + 1, column: frame.columnNumber })
			if (position.source) {
				source = position.source.replace(/^(\.\.\/)+/, "")
				name = position.name || name
			}
		}
		const match = source.match(/node_modules\/(?:\.bun\/[^/]+\/node_modules\/)?((?:@[^/]+\/)?[^/]+)/)
		const grouped = match ? `pkg:${match[1]}` : source
		byFile.set(grouped, (byFile.get(grouped) ?? 0) + microseconds)
		const key = `${name} @ ${source.split("/").slice(-2).join("/")}`
		byFunction.set(key, (byFunction.get(key) ?? 0) + microseconds)
	}
	for (const consumer of consumers.values()) {
		consumer?.destroy?.()
	}
	const top = (map, limit) => [...map.entries()].sort((first, second) => second[1] - first[1]).slice(0, limit).map(([name, microseconds]) => ({ name, ms: Math.round(microseconds / 100) / 10, pct: Math.round((microseconds / total) * 1000) / 10 }))
	return { totalActiveMs: Math.round(total / 100) / 10, idleMs: Math.round(idle / 100) / 10, byPackageOrFile: top(byFile, 25), byFunction: top(byFunction, topFunctions), byBundle: top(byBundle, 15) }
}
