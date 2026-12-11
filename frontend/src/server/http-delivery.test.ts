import { describe, expect, test } from "bun:test"
import zlib from "node:zlib"
import {
	deliverDocument,
	documentCacheControl,
	immutableCacheControl,
	isCompressible,
	matchesEntityTag,
	pickEncoding,
	revalidateCacheControl,
	staticCacheControl,
} from "./http-delivery"

describe("pickEncoding", () => {
	test("prefers brotli over gzip", () => {
		expect(pickEncoding("gzip, deflate, br, zstd")).toBe("br")
	})

	test("falls back to gzip", () => {
		expect(pickEncoding("gzip, deflate")).toBe("gzip")
		expect(pickEncoding("*")).toBe("gzip")
	})

	test("honours q=0 refusals", () => {
		expect(pickEncoding("br;q=0, gzip")).toBe("gzip")
		expect(pickEncoding("br;q=0, gzip;q=0")).toBeNull()
	})

	test("returns null without a supported encoding", () => {
		expect(pickEncoding(null)).toBeNull()
		expect(pickEncoding("identity")).toBeNull()
	})
})

describe("staticCacheControl", () => {
	test("hashed assets are immutable", () => {
		expect(staticCacheControl("/assets/index-BIX_fI_g.js")).toBe(
			immutableCacheControl
		)
	})

	test("other files are revalidated", () => {
		expect(staticCacheControl("/favicon.ico")).toBe(revalidateCacheControl)
	})
})

describe("isCompressible", () => {
	test("covers text formats and skips binary ones", () => {
		expect(isCompressible("text/html; charset=utf-8")).toBe(true)
		expect(isCompressible("application/json")).toBe(true)
		expect(isCompressible("text/javascript;charset=utf-8")).toBe(true)
		expect(isCompressible("font/woff2")).toBe(false)
		expect(isCompressible(null)).toBe(false)
	})
})

describe("matchesEntityTag", () => {
	test("compares weakly and supports lists and wildcards", () => {
		expect(matchesEntityTag('W/"a"', 'W/"a"')).toBe(true)
		expect(matchesEntityTag('"a"', 'W/"a"')).toBe(true)
		expect(matchesEntityTag('"b", W/"a"', 'W/"a"')).toBe(true)
		expect(matchesEntityTag("*", 'W/"a"')).toBe(true)
		expect(matchesEntityTag('"b"', 'W/"a"')).toBe(false)
		expect(matchesEntityTag(null, 'W/"a"')).toBe(false)
	})
})

describe("deliverDocument", () => {
	const html = "<html>" + "<p>hello</p>".repeat(200) + "</html>"
	const document = () =>
		new Response(html, { headers: { "content-type": "text/html" } })

	test("compresses with brotli and sets a private no-cache policy", async () => {
		const response = deliverDocument(
			new Request("http://localhost/", {
				headers: { "accept-encoding": "br, gzip" },
			}),
			document()
		)
		expect(response.headers.get("content-encoding")).toBe("br")
		expect(response.headers.get("cache-control")).toBe(documentCacheControl)
		expect(response.headers.get("vary")).toContain("accept-encoding")
		const body = Buffer.from(await response.arrayBuffer())
		expect(zlib.brotliDecompressSync(body).toString()).toBe(html)
	})

	test("compresses with gzip when brotli is not accepted", async () => {
		const response = deliverDocument(
			new Request("http://localhost/", {
				headers: { "accept-encoding": "gzip" },
			}),
			document()
		)
		expect(response.headers.get("content-encoding")).toBe("gzip")
		const body = Buffer.from(await response.arrayBuffer())
		expect(zlib.gunzipSync(body).toString()).toBe(html)
	})

	test("sends the body untouched without an accepted encoding", async () => {
		const response = deliverDocument(
			new Request("http://localhost/"),
			document()
		)
		expect(response.headers.get("content-encoding")).toBeNull()
		expect(await response.text()).toBe(html)
	})

	test("keeps a cache policy the handler set and skips binary bodies", async () => {
		const response = deliverDocument(
			new Request("http://localhost/", {
				headers: { "accept-encoding": "br" },
			}),
			new Response("x", {
				headers: {
					"content-type": "application/octet-stream",
					"cache-control": "no-store",
				},
			})
		)
		expect(response.headers.get("cache-control")).toBe("no-store")
		expect(response.headers.get("content-encoding")).toBeNull()
	})
})
