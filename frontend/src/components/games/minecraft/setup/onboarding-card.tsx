import { SettingsList } from "@/components/shared/settings-section"
import { SettingsRow } from "@/components/shared/settings-row"
import { Link, useParams } from "@tanstack/react-router"
import { CheckIcon, LoaderIcon } from "lucide-react"
import type { ReactNode } from "react"
import { useState } from "react"
import { CopyButton } from "@/components/shared/copy-button"
import {
	ApiKeyCreation,
	useApiKeyCreation,
} from "@/components/project/api-key-creation"
import { Button } from "@/components/ui/button"
import { Card, CardContent } from "@/components/ui/card"
import {
	PluginDownloads,
	pluginPlatforms,
} from "@/components/games/minecraft/setup/plugin-downloads"
import { useMinecraftOnboarding } from "@/lib/queries/games/minecraft-onboarding"
import { useProject } from "@/lib/project/use-project"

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
function OnboardingCard({ connected }: { connected: boolean }) {
	const { orgSlug, projectSlug } = useParams({
		from: "/_app/$orgSlug/$projectSlug",
	})
	const { project } = useProject(orgSlug, projectSlug)
	const {
		archived,
		canCreateKey,
		createOpen,
		setCreateOpen,
		apiKey,
		setApiKey,
	} = useApiKeyCreation(project)
	if (!project) {
		return null
	}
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
						<PluginDownloads />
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
						<SettingsList>
							{pluginPlatforms.map((platform) => {
								const command = `${platform.linkCommand} ${placeholder}`
								return (
									<SettingsRow key={platform.platform}>
										<div className="flex min-w-0 flex-1 flex-col gap-1">
											<span className="font-medium">{platform.platform}</span>
											<code className="rounded-md bg-muted px-2 py-1 font-mono text-xs break-all">
												{command}
											</code>
										</div>
										<CopyButton text={command} size="xs" />
									</SettingsRow>
								)
							})}
						</SettingsList>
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
			<ApiKeyCreation
				projectId={project.id}
				open={createOpen}
				onOpenChange={setCreateOpen}
				onCreated={setApiKey}
				defaultName="Minecraft plugin"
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
	if (isNew && !showedCard) {
		setShowedCard(true)
	}
	if (!isNew && !showedCard) {
		return children
	}
	return <OnboardingCard connected={hasServer} />
}
