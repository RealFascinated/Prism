import { Link, useParams } from "@tanstack/react-router"
import { CheckIcon, LoaderIcon } from "lucide-react"
import type { ReactNode } from "react"
import { useEffect, useState } from "react"
import { CopyButton } from "@/components/copy-button"
import { Card, CardContent } from "@/components/ui/card"
import { useMinecraftOnboarding } from "@/lib/queries/minecraft-onboarding"

const releasesUrl = "https://github.com/RealFascinated/Prism/releases"
const linkCommand = "/prism link <api_key>"
const velocityLinkCommand = "/prismv link <api_key>"
const bungeecordLinkCommand = "/prismb link <api_key>"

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
						Download the Prism jar for your platform (Paper or Folia, Velocity, or
						BungeeCord) from the{" "}
						<a
							className="underline underline-offset-4"
							href={releasesUrl}
							target="_blank"
							rel="noreferrer"
						>
							releases page
						</a>
						. Put it in your server&apos;s plugins folder and start the server.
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
