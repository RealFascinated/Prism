import { queryOptions } from "@tanstack/react-query"
import { createServerFn } from "@tanstack/react-start"
import { z } from "zod"
import { toApiError } from "./api-error"
import { api } from "./api"

/** Shown when the backend has no plugin manifest configured, so downloads are switched off. */
export const downloadsUnavailableMessage =
	"Downloads aren't available right now."

const genericManifestErrorMessage = "Couldn't load the download. Try again."

const pluginArtifactSchema = z.object({
	file: z.string().min(1),
	sha256: z.string().min(1),
	size: z.number().int().nonnegative(),
})

const pluginManifestSchema = z.object({
	version: z.string().min(1),
	releasedAt: z.string(),
	platforms: z.object({
		paper: pluginArtifactSchema,
		velocity: pluginArtifactSchema,
		bungeecord: pluginArtifactSchema,
	}),
})

/** A platform's jar as the page needs it: the manifest entry plus its absolute download URL. */
export type PluginArtifact = z.infer<typeof pluginArtifactSchema> & {
	downloadUrl: string
}

export type PluginManifest = {
	version: string
	releasedAt: string
	platforms: Record<PluginPlatform, PluginArtifact>
}

export type PluginPlatform = keyof z.infer<
	typeof pluginManifestSchema
>["platforms"]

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

/**
 * Fetches the plugin manifest on the server, so the browser never makes a cross-origin request.
 * The backend's update endpoint supplies the manifest URL; the manifest is then fetched from it.
 * Each artifact's `file` is relative to the manifest, so it is resolved to an absolute
 * `downloadUrl` here. Throws when downloads are unavailable, the manifest cannot be reached
 * or it does not match the shape.
 */
export const getPluginManifest = createServerFn({ method: "GET" }).handler(
	async (): Promise<PluginManifest> => {
		const update = await api.GET("/api/v1/plugins/minecraft/update")
		if (update.data === undefined) {
			const failure = toApiError(update.error, update.response)
			if (failure.code === "plugin_updates_unavailable") {
				throw new Error(downloadsUnavailableMessage)
			}
			throw failure
		}
		const manifestUrl = update.data.manifestUrl
		const response = await fetch(manifestUrl)
		if (!response.ok) {
			throw new Error(`Plugin manifest responded with ${response.status}`)
		}
		const manifest = pluginManifestSchema.parse(await response.json())
		const withDownloadUrl = (
			artifact: z.infer<typeof pluginArtifactSchema>
		) => ({
			...artifact,
			downloadUrl: new URL(artifact.file, manifestUrl).href,
		})
		return {
			version: manifest.version,
			releasedAt: manifest.releasedAt,
			platforms: {
				paper: withDownloadUrl(manifest.platforms.paper),
				velocity: withDownloadUrl(manifest.platforms.velocity),
				bungeecord: withDownloadUrl(manifest.platforms.bungeecord),
			},
		}
	}
)

/** The published plugin manifest, cached for the page's lifetime. */
export const pluginManifestQuery = queryOptions({
	queryKey: ["plugin-manifest"],
	queryFn: () => getPluginManifest(),
	staleTime: Infinity,
})
