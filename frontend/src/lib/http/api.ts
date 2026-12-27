import { redirect } from "@tanstack/react-router"
import { createIsomorphicFn } from "@tanstack/react-start"
import {
	appendResponseHeader,
	getRequestHeader,
	getRequestUrl,
} from "@tanstack/react-start/server"
import { createApiClient } from "@/lib/http/api-client"
import { isReturnPath, isSessionExpired, loginUrl } from "@/lib/account/session"

/** The backend address on the server comes from PRISM_API_URL, which `server.ts` requires at startup. */
const apiBaseUrl = createIsomorphicFn()
	.server(() => {
		const backendUrl = process.env.PRISM_API_URL
		if (!backendUrl) {
			throw new Error("PRISM_API_URL must be set to the backend base URL")
		}
		return backendUrl
	})
	.client(() => "")

/**
 * Forwards the visitor's session cookie on the server so loaders see the same user
 * as the browser, and passes the backend's cookies on to the browser. A visitor whose
 * session ended is sent to the login page, which returns them to this page afterwards:
 * by redirect while rendering on the server, by page load after a browser request
 * (every query and mutation goes through here, so no caller handles it).
 */
const apiFetch = createIsomorphicFn()
	.server(() => async (request: Request) => {
		const cookie = getRequestHeader("cookie")
		if (cookie) {
			request.headers.set("cookie", cookie)
		}
		const response = await fetch(request)
		for (const setCookie of response.headers.getSetCookie()) {
			appendResponseHeader("set-cookie", setCookie)
		}
		if (isSessionExpired(response.status, new URL(request.url).pathname)) {
			const { pathname, search } = getRequestUrl()
			const returnPath = pathname + search
			throw redirect({
				to: "/login",
				search: isReturnPath(returnPath) ? { redirect: returnPath } : {},
			})
		}
		return response
	})
	.client(() => async (request: Request) => {
		const response = await fetch(request)
		const { pathname, search } = window.location
		if (
			isSessionExpired(response.status, new URL(request.url).pathname) &&
			pathname !== "/login"
		) {
			window.location.assign(loginUrl(pathname + search))
		}
		return response
	})

type ApiClient = ReturnType<typeof createApiClient>

let apiClient: ApiClient | undefined

/**
 * The API client, built on first use so that importing this module (the test suite does,
 * with no backend configured) does not require PRISM_API_URL; the request that needs the
 * backend then fails with a clear error instead of sending it to a relative address.
 */
function getApiClient(): ApiClient {
	if (!apiClient) {
		apiClient = createApiClient({
			baseUrl: apiBaseUrl(),
			fetch: (request) => apiFetch()(request),
		})
	}
	return apiClient
}

/** The browser calls the same origin (`/api`, proxied in dev); the server calls the backend directly. */
export const api: ApiClient = new Proxy({} as ApiClient, {
	get(_emptyTarget, property) {
		const client = getApiClient()
		const value = Reflect.get(client, property, client)
		return typeof value === "function" ? value.bind(client) : value
	},
})
