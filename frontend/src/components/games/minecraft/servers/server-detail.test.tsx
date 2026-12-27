import { expect, test } from "bun:test"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { renderToStaticMarkup } from "react-dom/server"
import { resolveGameRange } from "@/lib/queries/games/game-page"
import {
	proxyOnlineNowQuery,
	proxyOnlineSeriesQuery,
} from "@/lib/queries/servers/server-analytics"
import { minecraftServersQuery } from "@/lib/queries/servers/servers"
import { ServerDetail } from "@/components/games/minecraft/servers/server-detail"

test.each(["velocity", "bungeecord"])(
	"regression: %s detail shows the proxy's reported count without backend visits",
	(software) => {
		const projectId = "project"
		const serverId = "proxy"
		const now = Date.parse("2026-12-20T12:00:00Z")
		const search = {}
		const range = resolveGameRange(search, now)
		const queryClient = new QueryClient()
		queryClient.setQueryData(minecraftServersQuery(projectId, false).queryKey, [
			{
				id: serverId,
				name: "Lobby proxy",
				software,
				plugin_version: "1.2.0",
				first_seen: "2026-12-19T12:00:00Z",
				last_seen: new Date(now).toISOString(),
				revision: 1,
				deletion_state: "ACTIVE",
				completed_units: 0,
				total_units: 0,
			},
		])
		queryClient.setQueryData(
			minecraftServersQuery(projectId, true).queryKey,
			[]
		)
		const from = "2026-12-19T12:00:00Z"
		const to = "2026-12-20T12:00:00Z"
		queryClient.setQueryData(
			proxyOnlineNowQuery(projectId, serverId).queryKey,
			{
				from,
				to,
				elapsed_ms: 0,
				timestamps: [Date.parse(to) / 1000 - 60],
				series: [{ group: { server: serverId }, values: [37] }],
			}
		)
		queryClient.setQueryData(
			proxyOnlineSeriesQuery(projectId, serverId, range).queryKey,
			{
				from,
				to,
				elapsed_ms: 0,
				timestamps: [Date.parse(from) / 1000],
				series: [{ group: {}, values: [42] }],
			}
		)

		const page = renderToStaticMarkup(
			<QueryClientProvider client={queryClient}>
				<ServerDetail
					projectId={projectId}
					serverId={serverId}
					now={now}
					search={search}
					onSearchChange={() => {}}
					canEditSettings={false}
				/>
			</QueryClientProvider>
		)

		expect(page).toMatch(/Online now<\/span><span[^>]*>37<\/span>/)
		expect(page).toMatch(/Peak online<\/span><span[^>]*>42<\/span>/)
	}
)
