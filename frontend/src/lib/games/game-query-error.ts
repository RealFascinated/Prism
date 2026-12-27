import { ApiError } from "@/lib/http/api-error"

/** What a Minecraft section says when its problem has no plain-language message. */
export const genericGameQueryError = "Something went wrong loading this page"

/**
 * The messages for the problem codes a Minecraft section can hit. Keyed by the API's problem
 * `code`, so a changed detail string never changes what the page shows.
 */
const messagesByCode = new Map<string, string>([
	["unknown_actor_kind", "Nothing has been recorded for this page yet."],
	["actor_kind_not_found", "Nothing has been recorded for this page yet."],
	["minecraft_not_enabled", "This page is not available for this project."],
	["forbidden", "You do not have permission to view this."],
])

/**
 * The text a failed Minecraft section shows. Only known problem codes get their own message;
 * every other error, including a network failure, shows the generic message, so internal detail
 * never reaches the page.
 *
 * @param error the query error the section holds
 */
export function gameQueryErrorMessage(error: unknown): string {
	if (error instanceof ApiError && error.code !== undefined) {
		return messagesByCode.get(error.code) ?? genericGameQueryError
	}
	return genericGameQueryError
}
