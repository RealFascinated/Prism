import { createIsomorphicFn } from "@tanstack/react-start"
import { getCookie } from "@tanstack/react-start/server"
import createClient, { type Middleware } from "openapi-fetch"
import type { paths } from "@/api/schema"

const CSRF_COOKIE_NAME = "XSRF-TOKEN"
const CSRF_HEADER_NAME = "X-XSRF-TOKEN"
const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS", "TRACE"])

/** Reads from the incoming request on the server (state-changing queries run there too) and from `document.cookie` in the browser. */
const readCookie = createIsomorphicFn()
	.server((name: string) => getCookie(name))
	.client((name: string) => {
		for (const part of document.cookie.split("; ")) {
			const separatorIndex = part.indexOf("=")
			if (separatorIndex !== -1 && part.slice(0, separatorIndex) === name) {
				return decodeURIComponent(part.slice(separatorIndex + 1))
			}
		}
		return undefined
	})

/** Copies the CSRF cookie into the request header on every state-changing request. */
const csrfMiddleware: Middleware = {
	onRequest({ request }) {
		if (SAFE_METHODS.has(request.method.toUpperCase())) {
			return undefined
		}
		const token = readCookie(CSRF_COOKIE_NAME)
		if (token !== undefined) {
			request.headers.set(CSRF_HEADER_NAME, token)
		}
		return request
	},
}

type ApiClientOptions = {
	baseUrl: string
	fetch?: (request: Request) => Promise<Response>
}

export function createApiClient(options: ApiClientOptions) {
	const client = createClient<paths>({
		baseUrl: options.baseUrl,
		credentials: "include",
		fetch: options.fetch,
	})
	client.use(csrfMiddleware)
	return client
}
