import { expect, test } from "bun:test"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { renderToStaticMarkup } from "react-dom/server"
import {
	dailyTemplate,
	playerMetric,
	playerQuery,
} from "@/lib/queries/players/players"
import { useReturningPlayersStat } from "@/components/games/minecraft/network/network-stats"

test("regression: a returning average below one player is not rounded to zero", () => {
	const projectId = "project"
	const range = { from: "now-7d", to: "now" }
	const queryClient = new QueryClient()
	queryClient.setQueryData(
		playerQuery(
			projectId,
			dailyTemplate([playerMetric.returningActors], undefined),
			range
		).queryKey,
		{
			from: "2026-12-10T00:00:00Z",
			to: "2026-12-13T00:00:00Z",
			elapsed_ms: 0,
			series: [
				{ metric: playerMetric.returningActors, group: {}, values: [1, 0, 0] },
			],
		}
	)

	function Figure() {
		const stat = useReturningPlayersStat({
			projectId,
			serverId: undefined,
			range,
			previousRange: null,
			compare: false,
			refetchInterval: false,
			locale: "en-US",
		} as unknown as Parameters<typeof useReturningPlayersStat>[0])
		return <span>{stat.value}</span>
	}

	const markup = renderToStaticMarkup(
		<QueryClientProvider client={queryClient}>
			<Figure />
		</QueryClientProvider>
	)

	expect(markup).toBe("<span>0.3</span>")
})
