/**
 * Writes a brotli (`.br`) and gzip (`.gz`) copy next to every compressible
 * file of the client build, so the production server can send them without
 * compressing on the request path. Run after `vite build`.
 */
import { readdir } from "node:fs/promises"
import path from "node:path"
import zlib from "node:zlib"

const clientDirectory = path.resolve(import.meta.dir, "../dist/client")
const compressibleExtensions = new Set([
	".js",
	".css",
	".html",
	".svg",
	".json",
	".txt",
	".ico",
])
const minimumBytes = 512

let compressedFiles = 0
for (const entry of await readdir(clientDirectory, {
	recursive: true,
	withFileTypes: true,
})) {
	const filePath = path.join(entry.parentPath, entry.name)
	if (!entry.isFile() || !compressibleExtensions.has(path.extname(filePath))) {
		continue
	}
	const content = Buffer.from(await Bun.file(filePath).arrayBuffer())
	if (content.length < minimumBytes) {
		continue
	}
	const brotli = zlib.brotliCompressSync(content, {
		params: {
			[zlib.constants.BROTLI_PARAM_QUALITY]: zlib.constants.BROTLI_MAX_QUALITY,
			[zlib.constants.BROTLI_PARAM_SIZE_HINT]: content.length,
		},
	})
	const gzip = zlib.gzipSync(content, { level: 9 })
	let written = false
	if (brotli.length < content.length) {
		await Bun.write(`${filePath}.br`, brotli)
		written = true
	}
	if (gzip.length < content.length) {
		await Bun.write(`${filePath}.gz`, gzip)
		written = true
	}
	if (written) {
		compressedFiles++
	}
}
console.log(`precompressed ${compressedFiles} files in ${clientDirectory}`)
