import { GameQueryState } from "@/components/games/game-query-state"
import { SettingsList } from "@/components/shared/settings-section"
import { SettingsRow } from "@/components/shared/settings-row"
import { useQuery } from "@tanstack/react-query"
import { DownloadIcon } from "lucide-react"
import { Button } from "@/components/ui/button"
import {
	pluginManifestErrorMessage,
	pluginManifestQuery,
	type PluginArtifact,
	type PluginPlatform,
} from "@/lib/games/plugin-manifest"

/** The platforms a plugin jar exists for, with the command that links a server running it. */
export const pluginPlatforms = [
	{
		platform: "Paper / Folia",
		hint: "For Paper and Folia servers",
		manifestPlatform: "paper",
		linkCommand: "/prism link",
	},
	{
		platform: "Velocity",
		hint: "For Velocity proxies",
		manifestPlatform: "velocity",
		linkCommand: "/prismv link",
	},
	{
		platform: "BungeeCord",
		hint: "For BungeeCord and Waterfall proxies",
		manifestPlatform: "bungeecord",
		linkCommand: "/prismb link",
	},
] as const satisfies readonly {
	platform: string
	hint: string
	manifestPlatform: PluginPlatform
	linkCommand: string
}[]

/**
 * The download link for one platform. Disabled until the manifest has loaded, so there is
 * never a link to a jar that is not known yet.
 *
 * @param props.artifact the platform's jar from the manifest, undefined while it loads
 */
function DownloadButton({
	artifact,
}: {
	artifact: PluginArtifact | undefined
}) {
	if (!artifact) {
		return (
			<Button variant="outline" size="sm" disabled>
				<DownloadIcon />
				Download
			</Button>
		)
	}
	return (
		<Button
			variant="outline"
			size="sm"
			nativeButton={false}
			render={
				<a href={artifact.downloadUrl} target="_blank" rel="noreferrer" />
			}
		>
			<DownloadIcon />
			Download
		</Button>
	)
}

/**
 * The latest plugin jar for each platform with its version and a download link, shared by the
 * onboarding card and the project settings.
 */
export function PluginDownloads() {
	const pluginManifest = useQuery(pluginManifestQuery)
	return (
		<>
			{(pluginManifest.isPending || pluginManifest.isError) && (
				<GameQueryState
					pending={pluginManifest.isPending}
					error={pluginManifest.error}
					errorMessage={pluginManifestErrorMessage(pluginManifest.error)}
					onRetry={() => void pluginManifest.refetch()}
					empty={false}
				>
					{null}
				</GameQueryState>
			)}
			<SettingsList>
				{pluginPlatforms.map((platform) => (
					<SettingsRow key={platform.platform}>
						<div className="flex min-w-0 flex-1 flex-col gap-0.5">
							<div className="flex flex-wrap items-baseline gap-2">
								<span className="font-medium">{platform.platform}</span>
								{pluginManifest.data && (
									<span className="text-xs text-muted-foreground tabular-nums">
										v{pluginManifest.data.version}
									</span>
								)}
							</div>
							<span className="text-xs text-muted-foreground">
								{platform.hint}
							</span>
						</div>
						<DownloadButton
							artifact={
								pluginManifest.data?.platforms[platform.manifestPlatform]
							}
						/>
					</SettingsRow>
				))}
			</SettingsList>
		</>
	)
}
