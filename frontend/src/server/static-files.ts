import path from "node:path"
import {
	matchesEntityTag,
	pickEncoding,
	staticCacheControl,
	type ContentEncoding,
} from "./http-delivery"

const sidecarSuffix: Record<ContentEncoding, string> = {
	br: ".br",
	gzip: ".gz",
}

/**
 * Serves a file from the client build, or null when the path is not a file
 * inside `root`. A precompressed `.br`/`.gz` sibling written by the build is
 * sent when the client accepts it. Validators are cheap (size and mtime) and
 * answer conditional requests with 304.
 */
export async function serveStaticFile(
	request: Request,
	root: string,
	pathname: string
): Promise<Response | null> {
	const filePath = path.join(root, pathname)
	if (pathname === "/" || !filePath.startsWith(root + path.sep)) {
		return null
	}
	const file = Bun.file(filePath)
	if (!(await file.exists())) {
		return null
	}
	const encoding = pickEncoding(request.headers.get("accept-encoding"))
	const sidecar = encoding && Bun.file(filePath + sidecarSuffix[encoding])
	const compressed = sidecar && (await sidecar.exists()) ? sidecar : null
	const source = compressed ?? file
	const entityTag = `W/"${source.size.toString(16)}-${Math.trunc(source.lastModified).toString(16)}${compressed ? `-${encoding}` : ""}"`
	const headers: Record<string, string> = {
		"cache-control": staticCacheControl(pathname),
		etag: entityTag,
		vary: "accept-encoding",
	}
	if (matchesEntityTag(request.headers.get("if-none-match"), entityTag)) {
		return new Response(null, { status: 304, headers })
	}
	headers["content-type"] = file.type
	if (compressed && encoding) {
		headers["content-encoding"] = encoding
	}
	return new Response(source, { headers })
}
