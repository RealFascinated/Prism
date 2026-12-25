import { Readable } from "node:stream"
import zlib from "node:zlib"

export type ContentEncoding = "br" | "gzip"

const compressibleType =
	/^(text\/|application\/(javascript|json|xml|manifest\+json|.*\+json|.*\+xml)|image\/(svg\+xml|x-icon|vnd\.microsoft\.icon))/

/** Hashed build output under `/assets/` never changes for a given URL. */
const immutableCacheControl = "public, max-age=31536000, immutable"

/** Other static files keep a stable URL, so they are revalidated on every use. */
const revalidateCacheControl = "public, no-cache"

/** Flags and logos change rarely: a replaced file can stay stale for up to a day. */
const dailyCacheControl = "public, max-age=86400"

const dailyCachedPaths = new Set([
	"/prism.svg",
	"/apple-touch-icon.png",
	"/favicon.ico",
])

/** Documents depend on the session cookie, so shared caches must not store them. */
const documentCacheControl = "private, no-cache"

/**
 * Cache policy for a static file that exists on disk. A missing file under
 * `/flags/` never reaches this: it falls through to the document handler.
 */
export function staticCacheControl(pathname: string): string {
	if (pathname.startsWith("/assets/")) {
		return immutableCacheControl
	}
	if (pathname.startsWith("/flags/") || dailyCachedPaths.has(pathname)) {
		return dailyCacheControl
	}
	return revalidateCacheControl
}

function isCompressible(contentType: string | null): boolean {
	return !!contentType && compressibleType.test(contentType)
}

/**
 * Picks the best supported encoding from an `Accept-Encoding` header, brotli
 * before gzip, honouring `q=0` as a refusal.
 */
export function pickEncoding(
	acceptEncoding: string | null
): ContentEncoding | null {
	if (!acceptEncoding) {
		return null
	}
	const accepted = new Map<string, number>()
	for (const part of acceptEncoding.split(",")) {
		const [name, ...parameters] = part.trim().toLowerCase().split(";")
		const quality = parameters
			.map((parameter) => /^\s*q\s*=\s*([\d.]+)\s*$/.exec(parameter))
			.find((match) => match)?.[1]
		accepted.set(name, quality === undefined ? 1 : Number(quality))
	}
	if ((accepted.get("br") ?? 0) > 0) {
		return "br"
	}
	// A listed gzip overrides the `*` wildcard, so `gzip;q=0, *` refuses gzip.
	const gzipQuality = accepted.has("gzip")
		? accepted.get("gzip")
		: accepted.get("*")
	if ((gzipQuality ?? 0) > 0) {
		return "gzip"
	}
	return null
}

/** Whether an `If-None-Match` header matches the entity tag (weak comparison). */
export function matchesEntityTag(
	ifNoneMatch: string | null,
	entityTag: string
): boolean {
	if (!ifNoneMatch) {
		return false
	}
	const strip = (value: string) => value.trim().replace(/^W\//, "")
	return (
		ifNoneMatch.trim() === "*" ||
		ifNoneMatch.split(",").some((value) => strip(value) === strip(entityTag))
	)
}

/**
 * Compresses a streamed body, flushing after every chunk so a streamed HTML
 * document keeps reaching the browser as the server produces it. Brotli runs
 * at a low quality because it is on the request path.
 */
function compressStream(
	body: ReadableStream<Uint8Array>,
	encoding: ContentEncoding
): ReadableStream<Uint8Array> {
	const compressor =
		encoding === "br"
			? zlib.createBrotliCompress({
					params: { [zlib.constants.BROTLI_PARAM_QUALITY]: 4 },
					flush: zlib.constants.BROTLI_OPERATION_FLUSH,
				})
			: zlib.createGzip({ level: 6, flush: zlib.constants.Z_SYNC_FLUSH })
	return Readable.toWeb(
		Readable.fromWeb(body as never).pipe(compressor)
	) as unknown as ReadableStream<Uint8Array>
}

/**
 * Applies the delivery headers of a dynamic response: a private no-cache
 * policy unless the handler set one, and compression for text bodies.
 */
export function deliverDocument(
	request: Request,
	response: Response
): Response {
	const headers = new Headers(response.headers)
	if (!headers.has("cache-control")) {
		headers.set("cache-control", documentCacheControl)
	}
	const encoding = pickEncoding(request.headers.get("accept-encoding"))
	const compress =
		encoding &&
		request.method !== "HEAD" &&
		response.body &&
		!headers.has("content-encoding") &&
		isCompressible(headers.get("content-type"))
	if (isCompressible(headers.get("content-type"))) {
		headers.append("vary", "accept-encoding")
	}
	if (!compress) {
		return new Response(response.body, {
			status: response.status,
			statusText: response.statusText,
			headers,
		})
	}
	headers.set("content-encoding", encoding)
	headers.delete("content-length")
	return new Response(compressStream(response.body, encoding), {
		status: response.status,
		statusText: response.statusText,
		headers,
	})
}
