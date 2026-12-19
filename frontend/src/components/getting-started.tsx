import { Link, getRouteApi } from "@tanstack/react-router"
import { CopyButton } from "@/components/copy-button"
import { Button } from "@/components/ui/button"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"

type Snippet = { label: string; code: string }

type Language = { value: string; label: string; snippets: Array<Snippet> }

function javaSnippets(url: string): Array<Snippet> {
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
			code: `try (PrismClient prismClient = new PrismClient("${url}", "YOUR_API_KEY")) {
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
			label: "Register a Minecraft server",
			code: `ServerIdentity identity = new ServerIdentity(serverId);
ServerRegistration.Proxy proxy = new ServerRegistration.Proxy(proxyServerId, "lobby");
prismClient.registerServer(new ServerRegistration(
	identity, "Lobby", "paper", "1.0.0", "1.21", proxy
));`,
		},
		{
			label: "Options and flushing",
			code: `PrismClient prismClient = PrismClient.builder()
	.baseUrl("${url}")
	.apiKey("YOUR_API_KEY")
	.flushInterval(Duration.ofSeconds(5))
	.maxBatchSize(500)
	.defaultProperties(Map.of("server", "eu1"))
	.errorListener((error) -> System.err.println(error.message()))
	.build();

prismClient.flush();`,
		},
	]
}

function typeScriptSnippets(url: string): Array<Snippet> {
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

const prism = new PrismClient("${url}", "YOUR_API_KEY")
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
			label: "Register a Minecraft server",
			code: `ServerIdentity identity = new ServerIdentity(serverId);
ServerRegistration.Proxy proxy = new ServerRegistration.Proxy(proxyServerId, "lobby");
prismClient.registerServer(new ServerRegistration(
	identity, "Lobby", "paper", "1.0.0", "1.21", proxy
));`,
		},
		{
			label: "Options and flushing",
			code: `const prism = new PrismClient("${url}", "YOUR_API_KEY", {
  flushInterval: 5000,
  maxBatchSize: 500,
  defaultProperties: { server: "eu1" },
  onError: (error) => console.warn(error.message),
})

await prism.flush()`,
		},
	]
}

type GettingStartedProps = { orgSlug: string; projectSlug: string }

export function GettingStarted({ orgSlug, projectSlug }: GettingStartedProps) {
	const { origin: url } = getRouteApi("__root__").useLoaderData()
	const languages: Array<Language> = [
		{
			value: "typescript",
			label: "TypeScript",
			snippets: typeScriptSnippets(url),
		},
		{ value: "java", label: "Java", snippets: javaSnippets(url) },
	]

	return (
		<section className="flex flex-col gap-4 rounded-xl border bg-card p-5">
			<div className="flex flex-wrap items-start justify-between gap-3">
				<div className="flex flex-col gap-0.5">
					<h2 className="text-[15px] font-semibold">Send your first event</h2>
					<p className="text-muted-foreground">
						Create an API key, then send events from your code. They show up
						here within seconds.
					</p>
				</div>
				<div className="flex flex-wrap gap-2">
					<Button
						size="sm"
						nativeButton={false}
						render={
							<Link
								to="/$orgSlug/$projectSlug/settings"
								params={{ orgSlug, projectSlug }}
								search={{ section: "api-keys" }}
							/>
						}
					>
						Create an API key
					</Button>
				</div>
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
								<h3 className="text-xs font-medium text-muted-foreground">
									{snippet.label}
								</h3>
								<div className="relative flex flex-col rounded-md border bg-muted/50">
									<pre className="overflow-x-auto p-3 font-mono text-xs leading-5 md:pr-24">
										{snippet.code}
									</pre>
									<div className="order-first self-end px-2 pt-2 md:absolute md:top-2 md:right-2 md:p-0">
										<CopyButton text={snippet.code} size="xs" />
									</div>
								</div>
							</div>
						))}
					</TabsContent>
				))}
			</Tabs>
		</section>
	)
}
