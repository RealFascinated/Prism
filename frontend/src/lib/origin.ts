import { createServerFn } from "@tanstack/react-start"
import { getRequestUrl } from "@tanstack/react-start/server"

/** The address visitors use to reach this site, so server and browser render the same URL in code samples. */
export const getPublicOrigin = createServerFn({ method: "GET" }).handler(
	() => getRequestUrl({ xForwardedHost: true, xForwardedProto: true }).origin
)
