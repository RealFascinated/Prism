import { createServerFn } from "@tanstack/react-start"
import { getRequestHeader } from "@tanstack/react-start/server"

const defaultLocale = "en-US"

/** The first valid language tag of an Accept-Language header, or en-US. */
export function localeFromAcceptLanguage(header: string | undefined) {
	const first = header?.split(",")[0]?.split(";")[0]?.trim()
	if (!first || first === "*") {
		return defaultLocale
	}
	try {
		return Intl.getCanonicalLocales(first)[0] ?? defaultLocale
	} catch {
		return defaultLocale
	}
}

/** Read on the server and passed down, so server and browser format numbers identically. */
export const getRequestLocale = createServerFn({ method: "GET" }).handler(() =>
	localeFromAcceptLanguage(getRequestHeader("accept-language"))
)
