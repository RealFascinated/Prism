/**
 * Stand-in for the production edge (Traefik + Cloudflare): one HTTPS origin with HTTP/2 that routes /api to the
 * backend and everything else to the frontend's production server (bun server.ts), and compresses text responses
 * with brotli or gzip like the edge does when the origin did not (COMPRESS=0 turns that off). Responses the origin
 * already encoded pass through untouched, and cache headers are never added, so what the browser sees is the app's own.
 * Env: PORT (4443), FRONTEND_URL (http://127.0.0.1:4001), API_URL (http://127.0.0.1:18080), CERT_DIR, COMPRESS.
 */
import { createSecureServer } from "node:http2"
import { readFileSync } from "node:fs"
import { request as httpRequest } from "node:http"
import zlib from "node:zlib"

const port = Number(process.env.PORT ?? 4443)
const frontendUrl = process.env.FRONTEND_URL ?? "http://127.0.0.1:4001"
const apiUrl = process.env.API_URL ?? "http://127.0.0.1:18080"
const compress = process.env.COMPRESS !== "0"
const certDir = process.env.CERT_DIR ?? "/mnt/data/liam/claude/temp/bench-fe/cert"
const compressible = /^(text\/|application\/(javascript|json|.*\+json|xml)|image\/svg)/
const hopHeaders = new Set(["connection", "keep-alive", "transfer-encoding", "upgrade", "host", "content-length", "content-encoding", "accept-encoding", "te", "proxy-connection", "keep-alive"])

const server = createSecureServer(
	{ key: readFileSync(`${certDir}/key.pem`), cert: readFileSync(`${certDir}/cert.pem`), allowHTTP1: true },
	(request, response) => {
		const path = request.url ?? "/"
		const target = new URL((path.startsWith("/api") ? apiUrl : frontendUrl) + path)
		const headers = {}
		for (const [name, value] of Object.entries(request.headers)) {
			if (!name.startsWith(":") && !hopHeaders.has(name) && value !== undefined) {
				headers[name] = Array.isArray(value) ? value.join(", ") : value
			}
		}
		const accepted = String(request.headers["accept-encoding"] ?? "")
		// The origin sees the client's Accept-Encoding, like behind a real proxy, and its encoded bytes pass through untouched.
		if (accepted) {
			headers["accept-encoding"] = accepted
		}
		const hasBody = request.method !== "GET" && request.method !== "HEAD"
		if (hasBody && request.headers["content-length"]) {
			headers["content-length"] = request.headers["content-length"]
		}
		const upstream = httpRequest({ hostname: target.hostname, port: target.port, path: target.pathname + target.search, method: request.method, headers })
		upstream.on("error", (error) => {
			response.writeHead(502)
			response.end(String(error))
		})
		upstream.on("response", (upstreamResponse) => {
			const responseHeaders = {}
			for (const [name, value] of Object.entries(upstreamResponse.headers)) {
				if (!hopHeaders.has(name) || name === "content-encoding" || name === "content-length") {
					responseHeaders[name] = value
				}
			}
			const type = upstreamResponse.headers["content-type"] ?? ""
			const alreadyEncoded = !!upstreamResponse.headers["content-encoding"]
			let body = upstreamResponse
			// A response the origin already encoded passes through exactly as sent: no re-compression, headers untouched.
			if (!alreadyEncoded && compress && compressible.test(type) && /\b(br|gzip)\b/.test(accepted)) {
				delete responseHeaders["content-length"]
				const brotli = /\bbr\b/.test(accepted)
				responseHeaders["content-encoding"] = brotli ? "br" : "gzip"
				responseHeaders.vary = "accept-encoding"
				body = upstreamResponse.pipe(
					brotli
						? zlib.createBrotliCompress({ params: { [zlib.constants.BROTLI_PARAM_QUALITY]: 4, [zlib.constants.BROTLI_PARAM_MODE]: zlib.constants.BROTLI_MODE_TEXT }, flush: zlib.constants.BROTLI_OPERATION_FLUSH })
						: zlib.createGzip({ level: 6 })
				)
			} else if (!alreadyEncoded) {
				delete responseHeaders["content-length"]
			}
			response.writeHead(upstreamResponse.statusCode ?? 502, responseHeaders)
			body.pipe(response)
		})
		if (hasBody) {
			request.pipe(upstream)
		} else {
			upstream.end()
		}
	}
)
server.listen(port, "127.0.0.1", () => console.log(`edge proxy https://127.0.0.1:${port} compress=${compress}`))
