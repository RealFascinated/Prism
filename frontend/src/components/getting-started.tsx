import { getRouteApi } from "@tanstack/react-router"
import { LoaderIcon } from "lucide-react"
import { useState } from "react"
import { CopyButton } from "@/components/copy-button"
import { CreateApiKeyDialog } from "@/components/create-api-key-dialog"
import { SecretRevealDialog } from "@/components/secret-reveal-dialog"
import { SettingsSection } from "@/components/settings-section"
import { Button } from "@/components/ui/button"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { projectIsAdmin } from "@/lib/entities"
import { useProject } from "@/lib/use-project"

type Snippet = { label: string; code: string }

type Language = { value: string; label: string; snippets: Array<Snippet> }

/** Shown in snippets until the user creates a key in this session. */
const apiKeyPlaceholder = "YOUR_API_KEY"

function javaSnippets(
	url: string,
	apiKey: string,
	minecraft: boolean
): Array<Snippet> {
	return [
		{
			label: "Install (Gradle)",
			code: `repositories {
	maven("https://maven.fascinated.cc/releases")
}

dependencies {
	implementation("cc.fascinated.prism:prism-client:0.4.0")
}`,
		},
		{
			label: "Install (Maven)",
			code: `<repositories>
	<repository>
		<id>fascinated</id>
		<url>https://maven.fascinated.cc/releases</url>
	</repository>
</repositories>

<dependency>
	<groupId>cc.fascinated.prism</groupId>
	<artifactId>prism-client</artifactId>
	<version>0.4.0</version>
</dependency>`,
		},
		{
			label: "Send an event",
			code: `try (PrismClient prismClient = new PrismClient("${url}", "${apiKey}")) {
	prismClient.queuePoint(new Point("page_view", 1, Map.of("plan", "pro")));
}`,
		},
		{
			label: "Metrics",
			code: `prismClient.counter("http.requests", Map.of("route", "/users")).add();

prismClient.gauge("queue.depth", Map.of("pool", "main")).set(42);

prismClient.histogram("http.latency_ms", Map.of("route", "/users")).record(12.5);`,
		},
		{
			label: "Options and flushing",
			code: `PrismClient prismClient = PrismClient.builder()
	.baseUrl("${url}")
	.apiKey("${apiKey}")
	.flushInterval(Duration.ofSeconds(5))
	.maxBatchSize(500)
	.defaultProperties(Map.of("server", "eu1"))
	.errorListener((error) -> System.err.println(error.message()))
	.build();

prismClient.flush();`,
		},
		...(minecraft
			? [
					{
						label: "Register a Minecraft server",
						code: `ServerIdentity identity = new ServerIdentity(serverId);
ServerRegistration.Proxy proxy = new ServerRegistration.Proxy(proxyServerId, "lobby");
prismClient.registerServer(new ServerRegistration(
	identity, "Lobby", "paper", "1.0.0", "1.21", proxy
));`,
					},
				]
			: []),
	]
}

function typeScriptSnippets(url: string, apiKey: string): Array<Snippet> {
	return [
		{
			label: "Install",
			code: `bun add prism-analytics-client@0.4.0
# or
npm i prism-analytics-client@0.4.0`,
		},
		{
			label: "Send an event",
			code: `import { Actor, PrismClient } from "prism-analytics-client"

const prism = new PrismClient("${url}", "${apiKey}")
const user = new Actor("actor", "user-42")
prism.queuePoint({ name: "page_view", value: 1, actor: user, properties: { plan: "pro" } })
await prism.close()`,
		},
		{
			label: "Actor traits",
			code: `prism.traits(new Actor("actor", "user-42"), { plan: "pro", region: "eu" })`,
		},
		{
			label: "Metrics",
			code: `prism.counter("http.requests", { route: "/users" }).add()

prism.gauge("queue.depth", { pool: "main" }).set(42)

prism.histogram("http.latency_ms", { route: "/users" }).record(12.5)`,
		},
		{
			label: "Options and flushing",
			code: `const prism = new PrismClient("${url}", "${apiKey}", {
  flushInterval: 5000,
  maxBatchSize: 500,
  defaultProperties: { server: "eu1" },
  onError: (error) => console.warn(error.message),
})

await prism.flush()`,
		},
	]
}

type SendEventsGuideProps = {
	orgSlug: string
	projectSlug: string
	/** Adds a spinner row at the end while the project is waiting for its first event. */
	waiting?: boolean
}

/**
 * The guide for sending events: create an API key here, then copy a client snippet. The key
 * created in this card replaces the placeholder in every snippet.
 *
 * @param props.orgSlug the org the project belongs to
 * @param props.projectSlug the project to create keys for and send events to
 * @param props.waiting true while the project has no events yet
 */
export function SendEventsGuide({
	orgSlug,
	projectSlug,
	waiting = false,
}: SendEventsGuideProps) {
	const { origin: url } = getRouteApi("__root__").useLoaderData()
	const { project } = useProject(orgSlug, projectSlug)
	const [createOpen, setCreateOpen] = useState(false)
	const [createdKey, setCreatedKey] = useState<string>()
	const [apiKey, setApiKey] = useState<string>()
	const archived = !!project?.archivedAt
	const canCreateKey =
		project !== undefined && projectIsAdmin(project) && !archived
	const snippetKey = apiKey ?? apiKeyPlaceholder
	const languages: Array<Language> = [
		{
			value: "typescript",
			label: "TypeScript",
			snippets: typeScriptSnippets(url, snippetKey),
		},
		{
			value: "java",
			label: "Java",
			snippets: javaSnippets(url, snippetKey, project?.type === "minecraft"),
		},
	]

	return (
		<div className="flex flex-col gap-4 rounded-lg border bg-card p-5">
			<div className="flex flex-wrap items-start justify-between gap-3">
				<div className="flex flex-col gap-0.5">
					<h2 className="text-[15px] font-semibold">Send your first event</h2>
					<p className="text-muted-foreground">
						Create an API key, then send events from your code. They show up on
						the Overview within seconds.
					</p>
					{project && !canCreateKey && (
						<span className="text-xs text-muted-foreground">
							{archived
								? "This project is archived."
								: "Only project admins can create API keys."}
						</span>
					)}
				</div>
				<Button
					size="sm"
					disabled={!canCreateKey}
					onClick={() => setCreateOpen(true)}
				>
					Create API key
				</Button>
			</div>
			<Tabs defaultValue="typescript">
				<TabsList variant="line">
					{languages.map((language) => (
						<TabsTrigger key={language.value} value={language.value}>
							{language.label}
						</TabsTrigger>
					))}
				</TabsList>
				{languages.map((language) => (
					<TabsContent
						key={language.value}
						value={language.value}
						className="flex flex-col gap-4"
					>
						{language.snippets.map((snippet) => (
							<div key={snippet.label} className="flex flex-col gap-1.5">
								<div className="flex items-center justify-between gap-2">
									<h3 className="text-xs font-medium text-muted-foreground">
										{snippet.label}
									</h3>
									<CopyButton text={snippet.code} size="xs" />
								</div>
								<pre className="overflow-x-auto rounded-md border bg-muted/50 p-3 font-mono text-xs leading-5">
									{snippet.code}
								</pre>
							</div>
						))}
					</TabsContent>
				))}
			</Tabs>
			{waiting && (
				<div
					role="status"
					className="flex items-center gap-2 text-sm text-muted-foreground"
				>
					<LoaderIcon className="size-4 animate-spin" />
					Waiting for the first event
				</div>
			)}
			{project && (
				<>
					<CreateApiKeyDialog
						projectId={project.id}
						open={createOpen}
						onOpenChange={setCreateOpen}
						onCreated={(key) => {
							setCreatedKey(key)
							setApiKey(key)
						}}
						defaultName="Event client"
						defaultKind="SECRET"
					/>
					<SecretRevealDialog
						title="Your new API key"
						secret={createdKey}
						copyLabel="Copy key"
						onClose={() => setCreatedKey(undefined)}
					/>
				</>
			)}
		</div>
	)
}

/**
 * The Settings section that holds the send-events guide.
 *
 * @param props.orgSlug the org the project belongs to
 * @param props.projectSlug the project to send events to
 */
export function GettingStarted({
	orgSlug,
	projectSlug,
}: {
	orgSlug: string
	projectSlug: string
}) {
	return (
		<SettingsSection title="Send events">
			<SendEventsGuide orgSlug={orgSlug} projectSlug={projectSlug} />
		</SettingsSection>
	)
}
