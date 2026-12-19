import { useQuery } from "@tanstack/react-query"
import { Link, useParams } from "@tanstack/react-router"
import { CheckIcon, DownloadIcon, LoaderIcon } from "lucide-react"
import type { ReactNode } from "react"
import { useEffect, useState } from "react"
import { CopyButton } from "@/components/copy-button"
import { CreateApiKeyDialog } from "@/components/create-api-key-dialog"
import { SecretRevealDialog } from "@/components/secret-reveal-dialog"
import { Button } from "@/components/ui/button"
import { Card, CardContent } from "@/components/ui/card"
import { useMinecraftOnboarding } from "@/lib/queries/minecraft-onboarding"
import { projectIsAdmin } from "@/lib/entities"
import {
	pluginManifestErrorMessage,
	pluginManifestQuery,
	type PluginArtifact,
	type PluginPlatform,
} from "@/lib/plugin-manifest"
import { useProject } from "@/lib/use-project"

const platforms = [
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

function Step({ number, children }: { number: number; children: ReactNode }) {
	return (
		<li className="flex gap-3">
			<span className="text-sm text-muted-foreground tabular-nums">
				{number}.
			</span>
			<div className="flex min-w-0 flex-1 flex-col gap-2 text-sm">
				{children}
			</div>
		</li>
	)
}

/**
 * The setup card a new Minecraft project shows in place of its pages: the steps to install the
 * plugin, create a key and link the first server. The last step follows the first registration.
 *
 * @param props.connected true once a server has registered with the project
 */
export function OnboardingCard({ connected }: { connected: boolean }) {
	const { orgSlug, projectSlug } = useParams({
		from: "/_app/$orgSlug/$projectSlug",
	})
	const { project } = useProject(orgSlug, projectSlug)
	const [createOpen, setCreateOpen] = useState(false)
	const [createdKey, setCreatedKey] = useState<string>()
	const [apiKey, setApiKey] = useState<string>()
	const pluginManifest = useQuery(pluginManifestQuery)
	if (!project) {
		return null
	}
	const archived = !!project.archivedAt
	const canCreateKey = projectIsAdmin(project) && !archived
	const placeholder = apiKey ?? "<api_key>"
	return (
		<Card>
			<CardContent className="flex flex-col gap-4">
				<h2 className="text-[15px] font-semibold">Connect your first server</h2>
				<ol className="flex flex-col gap-4">
					<Step number={1}>
						<div>
							Choose your platform, put the jar in your server&apos;s plugins
							folder and restart the server.
						</div>
						{pluginManifest.isError && (
							<div className="flex flex-wrap items-center gap-2 text-destructive">
								<span>{pluginManifestErrorMessage(pluginManifest.error)}</span>
								<Button
									variant="outline"
									size="xs"
									onClick={() => pluginManifest.refetch()}
								>
									Retry
								</Button>
							</div>
						)}
						<ul className="flex flex-col divide-y overflow-hidden rounded-md border">
							{platforms.map((platform) => (
								<li
									key={platform.platform}
									className="flex flex-wrap items-center justify-between gap-2 px-3 py-2"
								>
									<div className="flex min-w-0 flex-col gap-0.5">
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
								</li>
							))}
						</ul>
					</Step>
					<Step number={2}>
						<div className="flex flex-col gap-2">
							<div className="flex flex-wrap items-center gap-2">
								<span>Create a secret API key for this project.</span>
								<Button
									size="xs"
									disabled={!canCreateKey}
									onClick={() => setCreateOpen(true)}
								>
									Create API key
								</Button>
							</div>
							{!canCreateKey && (
								<span className="text-xs text-muted-foreground">
									{archived
										? "This project is archived."
										: "Only project admins can create API keys."}
								</span>
							)}
							<span className="text-xs text-muted-foreground">
								You can also{" "}
								<Link
									className="underline underline-offset-4"
									to="/$orgSlug/$projectSlug/settings"
									params={{ orgSlug, projectSlug }}
									search={{ section: "api-keys" }}
								>
									manage API keys in project settings
								</Link>
								.
							</span>
						</div>
					</Step>
					<Step number={3}>
						<span>
							Run the command for your platform in the server console.
						</span>
						<ul className="flex flex-col divide-y overflow-hidden rounded-md border">
							{platforms.map((platform) => {
								const command = `${platform.linkCommand} ${placeholder}`
								return (
									<li
										key={platform.platform}
										className="flex flex-wrap items-center justify-between gap-2 px-3 py-2"
									>
										<div className="flex min-w-0 flex-col gap-1">
											<span className="font-medium">{platform.platform}</span>
											<code className="rounded-md bg-muted px-2 py-1 font-mono text-xs break-all">
												{command}
											</code>
										</div>
										<CopyButton text={command} size="xs" />
									</li>
								)
							})}
						</ul>
					</Step>
					<Step number={4}>
						<span className="flex items-center gap-2">
							{connected ? (
								<>
									<CheckIcon className="size-4" />
									First server connected
								</>
							) : (
								<>
									<LoaderIcon className="size-4 animate-spin" />
									Waiting for the first server
								</>
							)}
						</span>
					</Step>
				</ol>
			</CardContent>
			<CreateApiKeyDialog
				projectId={project.id}
				open={createOpen}
				onOpenChange={setCreateOpen}
				onCreated={(key) => {
					setCreatedKey(key)
					setApiKey(key)
				}}
				defaultName="Minecraft plugin"
				defaultKind="SECRET"
			/>
			<SecretRevealDialog
				title="Your new API key"
				secret={createdKey}
				copyLabel="Copy key"
				onClose={() => setCreatedKey(undefined)}
			/>
		</Card>
	)
}

/**
 * Shows the setup card in place of a Minecraft page while the project is new, and the page once
 * it has data. Once the card has shown, it stays for this visit so the last step can flip to
 * done; a reload shows the page with its data.
 *
 * @param props.projectId the project from the route
 * @param props.children the page the card replaces while the project is new
 */
export function MinecraftOnboardingGate({
	projectId,
	children,
}: {
	projectId: string
	children: ReactNode
}) {
	const { isNew, hasServer } = useMinecraftOnboarding(projectId)
	const [showedCard, setShowedCard] = useState(false)
	useEffect(() => {
		if (isNew) {
			setShowedCard(true)
		}
	}, [isNew])
	if (!isNew && !showedCard) {
		return children
	}
	return <OnboardingCard connected={hasServer} />
}
