import { Link, useParams } from "@tanstack/react-router"
import { CheckIcon, DownloadIcon, LoaderIcon } from "lucide-react"
import type { ReactNode } from "react"
import { useEffect, useState } from "react"
import { CopyButton } from "@/components/copy-button"
import { Button } from "@/components/ui/button"
import { Card, CardContent } from "@/components/ui/card"
import { useMinecraftOnboarding } from "@/lib/queries/minecraft-onboarding"

const releaseDownloadBaseUrl =
	"https://github.com/RealFascinated/Prism/releases/latest/download"
const linkCommand = "/prism link <api_key>"
const velocityLinkCommand = "/prismv link <api_key>"
const bungeecordLinkCommand = "/prismb link <api_key>"

const downloads = [
	{
		platform: "Paper / Folia",
		hint: "For Paper and Folia servers",
		url: `${releaseDownloadBaseUrl}/prism-paper.jar`,
	},
	{
		platform: "Velocity",
		hint: "For Velocity proxies",
		url: `${releaseDownloadBaseUrl}/prism-velocity.jar`,
	},
	{
		platform: "BungeeCord",
		hint: "For BungeeCord and Waterfall proxies",
		url: `${releaseDownloadBaseUrl}/prism-bungeecord.jar`,
	},
]

/**
 * One numbered step of the setup card: its text, and an optional snippet with a copy button.
 *
 * @param props.snippet the command the step copies, shown in monospace
 */
function Step({
	number,
	children,
	snippet,
}: {
	number: number
	children: ReactNode
	snippet?: string
}) {
	return (
		<li className="flex gap-3">
			<span className="text-sm text-muted-foreground tabular-nums">
				{number}.
			</span>
			<div className="flex min-w-0 flex-1 flex-col gap-2 text-sm">
				<div>{children}</div>
				{snippet && (
					<div className="flex flex-wrap items-center gap-2">
						<code className="rounded-md bg-muted px-2 py-1 font-mono text-xs break-all">
							{snippet}
						</code>
						<CopyButton text={snippet} size="xs" />
					</div>
				)}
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
	return (
		<Card>
			<CardContent className="flex flex-col gap-4">
				<h2 className="text-[15px] font-semibold">Connect your first server</h2>
				<ol className="flex flex-col gap-4">
					<Step number={1}>
						Choose your platform, put the jar in your server&apos;s plugins
						folder and restart the server.
						<ul className="mt-2 flex flex-col divide-y overflow-hidden rounded-md border">
							{downloads.map((download) => (
								<li
									key={download.platform}
									className="flex flex-wrap items-center justify-between gap-2 px-3 py-2"
								>
									<div className="flex min-w-0 flex-col gap-0.5">
										<span className="font-medium">{download.platform}</span>
										<span className="text-xs text-muted-foreground">
											{download.hint}
										</span>
									</div>
									<Button
										variant="outline"
										size="sm"
										nativeButton={false}
										render={
											<a href={download.url} target="_blank" rel="noreferrer" />
										}
									>
										<DownloadIcon />
										Download
									</Button>
								</li>
							))}
						</ul>
					</Step>
					<Step number={2}>
						Create a secret API key for this project in{" "}
						<Link
							className="underline underline-offset-4"
							to="/$orgSlug/$projectSlug/settings"
							params={{ orgSlug, projectSlug }}
						>
							project settings
						</Link>
						.
					</Step>
					<Step number={3} snippet={linkCommand}>
						On a Paper or Folia server console, run the command with your key.
						On Velocity, use{" "}
						<code className="font-mono text-xs">{velocityLinkCommand}</code>. On
						BungeeCord, use{" "}
						<code className="font-mono text-xs">{bungeecordLinkCommand}</code>.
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
