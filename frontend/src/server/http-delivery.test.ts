import { describe, expect, test } from "bun:test"
import zlib from "node:zlib"
import {
	deliverDocument,
	matchesEntityTag,
	pickEncoding,
	staticCacheControl,
} from "./http-delivery"

describe("pickEncoding", () => {
	test("prefers brotli, falls back to gzip, and returns null without a supported encoding", () => {
		expect(pickEncoding("gzip, deflate, br, zstd")).toBe("br")
		expect(pickEncoding("gzip, deflate")).toBe("gzip")
		expect(pickEncoding("*")).toBe("gzip")
		expect(pickEncoding(null)).toBeNull()
		expect(pickEncoding("identity")).toBeNull()
	})

	test("honours q=0 refusals", () => {
		expect(pickEncoding("br;q=0, gzip")).toBe("gzip")
		expect(pickEncoding("br;q=0, gzip;q=0")).toBeNull()
	})
})

describe("staticCacheControl", () => {
	test("hashed assets are immutable", () => {
		expect(staticCacheControl("/assets/index-BIX_fI_g.js")).toBe(
			"public, max-age=31536000, immutable"
		)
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

	test("compresses with brotli and sets a private no-cache policy, and sends the body untouched without an accepted encoding", async () => {
		const response = deliverDocument(
			new Request("http://localhost/", {
				headers: { "accept-encoding": "br, gzip" },
			}),
			document()
		)
		expect(response.headers.get("content-encoding")).toBe("br")
		expect(response.headers.get("cache-control")).toBe("private, no-cache")
		expect(response.headers.get("vary")).toContain("accept-encoding")
		const body = Buffer.from(await response.arrayBuffer())
		expect(zlib.brotliDecompressSync(body).toString()).toBe(html)

		const untouched = deliverDocument(new Request("http://localhost/"), document())
		expect(untouched.headers.get("content-encoding")).toBeNull()
		expect(await untouched.text()).toBe(html)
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
