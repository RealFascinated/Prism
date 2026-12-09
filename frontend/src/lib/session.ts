import { z } from "zod"

/** Endpoints that answer 401 as part of normal use (wrong password, no session yet), so a 401 there is not an expired session. */
const sessionOptionalPaths = ["/api/v1/auth", "/api/v1/setup"]

/** Whether a response means the visitor's session ended, as opposed to a 401 the page handles itself. */
export function isSessionExpired(status: number, pathname: string): boolean {
	return (
		status === 401 &&
		!sessionOptionalPaths.some(
			(base) => pathname === base || pathname.startsWith(`${base}/`)
		)
	)
}

/** A same-origin absolute path (`/a/b?c`); anything else, such as `//host`, a full URL or a path with control characters that browsers strip into `//host`, could send the visitor off-site after login. */
export function isReturnPath(value: string): boolean {
	if (!value.startsWith("/") || value.startsWith("//")) {
		return false
	}
	if (/[\\\s\p{Cc}]/u.test(value)) {
		return false
	}
	const base = "http://return-path.invalid"
	try {
		return new URL(value, base).origin === base
	} catch {
		return false
	}
}

/** The login page's search params: where to go after a successful login, and a notice to show above the form. */
export const loginSearchSchema = z.object({
	redirect: z.string().refine(isReturnPath).optional().catch(undefined),
	notice: z.literal("password-reset").optional().catch(undefined),
})

/** The `?token=` param of the emailed-link pages; a missing or malformed value becomes undefined so the page shows its invalid-link state. */
export const tokenSearchSchema = z.object({
	token: z.string().trim().min(1).max(512).optional().catch(undefined),
})

/** The login URL that returns the visitor to `returnPath` afterwards. */
export function loginUrl(returnPath: string): string {
	return returnPath === "/" || !isReturnPath(returnPath)
		? "/login"
		: `/login?redirect=${encodeURIComponent(returnPath)}`
}
