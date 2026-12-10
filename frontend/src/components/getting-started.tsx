import { Link, getRouteApi } from "@tanstack/react-router"
import { CopyButton } from "@/components/copy-button"
import { Button } from "@/components/ui/button"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"

function javaSnippet(url: string) {
	return `try (PrismClient prismClient = new PrismClient("${url}", "YOUR_API_KEY")) {
	prismClient.queuePoint(new Point("page_view", 1, Map.of("plan", "pro")));
}`
}

function typeScriptSnippet(url: string) {
	return `import { PrismClient } from "prism-analytics-client"

const prism = new PrismClient("${url}", "YOUR_API_KEY")
prism.queuePoint({ name: "page_view", value: 1, properties: { plan: "pro" } })
await prism.close()`
}

type GettingStartedProps = { orgSlug: string; projectSlug: string }

export function GettingStarted({ orgSlug, projectSlug }: GettingStartedProps) {
	const { origin: url } = getRouteApi("__root__").useLoaderData()
	const snippets = [
		{ value: "typescript", label: "TypeScript", code: typeScriptSnippet(url) },
		{ value: "java", label: "Java", code: javaSnippet(url) },
	]

	return (
		<section className="flex flex-col gap-4 rounded-lg border bg-card p-5">
			<div className="flex flex-wrap items-start justify-between gap-3">
				<div className="flex flex-col gap-0.5">
					<h2 className="text-[15px] font-semibold">Send your first event</h2>
					<p className="text-muted-foreground">
						Create an API key, then send events from your code. They show up
						here within seconds.
					</p>
				</div>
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
			<Tabs defaultValue="typescript">
				<TabsList variant="line">
					{snippets.map((snippet) => (
						<TabsTrigger key={snippet.value} value={snippet.value}>
							{snippet.label}
						</TabsTrigger>
					))}
				</TabsList>
				{snippets.map((snippet) => (
					<TabsContent key={snippet.value} value={snippet.value}>
						<div className="relative flex flex-col rounded-md border bg-muted/50">
							<pre className="overflow-x-auto p-3 font-mono text-xs leading-5 md:pr-24">
								{snippet.code}
							</pre>
							<div className="order-first self-end px-2 pt-2 md:absolute md:top-2 md:right-2 md:p-0">
								<CopyButton text={snippet.code} size="xs" />
							</div>
						</div>
					</TabsContent>
				))}
			</Tabs>
		</section>
	)
}
