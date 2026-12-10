/**
 * Stand-in for the production edge (Traefik + Cloudflare): one HTTPS origin with HTTP/2 that routes /api to the
 * backend and everything else to the frontend's production server (bun server.ts), and compresses text responses
 * with brotli or gzip like the edge does (COMPRESS=0 turns that off). The frontend ships no compression and no
 * cache headers itself; this proxy adds neither, so cache headers seen by the browser are the app's own.
 * Env: PORT (4443), FRONTEND_URL (http://127.0.0.1:4001), API_URL (http://127.0.0.1:18080), CERT_DIR, COMPRESS.
 */
import { createSecureServer } from "node:http2"
import { readFileSync } from "node:fs"
import { Readable } from "node:stream"
import zlib from "node:zlib"

const port = Number(process.env.PORT ?? 4443)
const frontendUrl = process.env.FRONTEND_URL ?? "http://127.0.0.1:4001"
const apiUrl = process.env.API_URL ?? "http://127.0.0.1:18080"
const compress = process.env.COMPRESS !== "0"
const certDir = process.env.CERT_DIR ?? "/mnt/data/liam/claude/temp/bench-fe/cert"
const compressible = /^(text\/|application\/(javascript|json|.*\+json|xml)|image\/svg)/
const hopHeaders = new Set(["connection", "keep-alive", "transfer-encoding", "upgrade", "host", "content-length", "content-encoding", "accept-encoding", "te", "proxy-connection"])

const server = createSecureServer(
	{ key: readFileSync(`${certDir}/key.pem`), cert: readFileSync(`${certDir}/cert.pem`), allowHTTP1: true },
	async (request, response) => {
		try {
			const path = request.url ?? "/"
			const target = (path.startsWith("/api") ? apiUrl : frontendUrl) + path
			const headers = {}
			for (const [name, value] of Object.entries(request.headers)) {
				if (!name.startsWith(":") && !hopHeaders.has(name) && value !== undefined) {
					headers[name] = Array.isArray(value) ? value.join(", ") : value
				}
			}
			const hasBody = request.method !== "GET" && request.method !== "HEAD"
			const upstream = await fetch(target, {
				method: request.method,
				headers,
				body: hasBody ? Readable.toWeb(request) : undefined,
				duplex: hasBody ? "half" : undefined,
				redirect: "manual",
			})
			const responseHeaders = {}
			for (const [name, value] of upstream.headers) {
				if (!hopHeaders.has(name) && name !== "set-cookie") {
					responseHeaders[name] = value
				}
			}
			const cookies = upstream.headers.getSetCookie()
			if (cookies.length > 0) {
				responseHeaders["set-cookie"] = cookies
			}
			const type = upstream.headers.get("content-type") ?? ""
			const accepted = String(request.headers["accept-encoding"] ?? "")
			let body = upstream.body ? Readable.fromWeb(upstream.body) : null
			if (compress && body && compressible.test(type) && /\b(br|gzip)\b/.test(accepted)) {
				const brotli = /\bbr\b/.test(accepted)
				responseHeaders["content-encoding"] = brotli ? "br" : "gzip"
				responseHeaders.vary = "accept-encoding"
				body = body.pipe(
					brotli
						? zlib.createBrotliCompress({ params: { [zlib.constants.BROTLI_PARAM_QUALITY]: 4, [zlib.constants.BROTLI_PARAM_MODE]: zlib.constants.BROTLI_MODE_TEXT } , flush: zlib.constants.BROTLI_OPERATION_FLUSH })
						: zlib.createGzip({ level: 6 })
				)
			}
			response.writeHead(upstream.status, responseHeaders)
			if (body) {
				body.pipe(response)
			} else {
				response.end()
			}
		} catch (error) {
			response.writeHead(502)
			response.end(String(error))
		}
	}
)
server.listen(port, "127.0.0.1", () => console.log(`edge proxy https://127.0.0.1:${port} compress=${compress}`))
