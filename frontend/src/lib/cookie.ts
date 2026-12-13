import { createIsomorphicFn } from "@tanstack/react-start"
import { getCookie } from "@tanstack/react-start/server"

/**
 * Reads a cookie by its exact name. On the server it reads the incoming request (state-changing queries run there too); in the browser it parses `document.cookie`.
 *
 * @return the decoded cookie value, or `undefined` when the cookie is not set
 */
export const readCookie = createIsomorphicFn()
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
