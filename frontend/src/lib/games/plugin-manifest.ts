import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { toApiError } from "@/lib/http/api-error"
import { api } from "@/lib/http/api"

/** Shown when the backend has no plugin manifest configured, so downloads are switched off. */
const downloadsUnavailableMessage = "Downloads aren't available right now."

const genericManifestErrorMessage = "Couldn't load the download. Try again."

/** A platform's jar with its absolute download URL, as the backend returns it. */
export type PluginArtifact = components["schemas"]["PluginArtifact"]

export type PluginManifest = components["schemas"]["PluginUpdateResponse"]

export type PluginPlatform = keyof PluginManifest["platforms"]

/**
 * The text the onboarding card shows when the manifest cannot be loaded. Only the
 * "downloads unavailable" case gets its own message; every other failure shows the generic one.
 *
 * @param error the query error the card holds
 */
export function pluginManifestErrorMessage(error: unknown): string {
	return error instanceof Error && error.message === downloadsUnavailableMessage
		? downloadsUnavailableMessage
		: genericManifestErrorMessage
}

/** The published plugin builds, cached for the page's lifetime. */
export const pluginManifestQuery = queryOptions({
	queryKey: ["plugin-manifest"],
	queryFn: async (): Promise<PluginManifest> => {
		const result = await api.GET("/api/v1/plugins/minecraft/update")
		if (result.data === undefined) {
			const failure = toApiError(result.error, result.response)
			if (failure.code === "plugin_updates_unavailable") {
				throw new Error(downloadsUnavailableMessage)
			}
			throw failure
		}
		return result.data
	},
	staleTime: Infinity,
})
