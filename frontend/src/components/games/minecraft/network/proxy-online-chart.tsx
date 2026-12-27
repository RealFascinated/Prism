import { useQuery } from "@tanstack/react-query"
import { bucketSecondsOf } from "@/lib/games/network-stats"
import {
	proxyOnlineNowQuery,
	proxyOnlineSeriesQuery,
} from "@/lib/queries/servers/server-analytics"
import type { TimeRange } from "@/lib/format/time-range"
import { figure } from "@/components/games/minecraft/page-kit"
import { ServerComparison } from "@/components/games/minecraft/servers/server-comparison"

type ProxyOnlineChartProps = {
	projectId: string
	serverId: string
	range: TimeRange
	previousRange: TimeRange | null
	compare: boolean
	refetchInterval: number | false
	locale: string
}

export function ProxyOnlineChart({
	projectId,
	serverId,
	range,
	previousRange,
	compare,
	refetchInterval,
	locale,
}: ProxyOnlineChartProps) {
	const current = useQuery({
		...proxyOnlineNowQuery(projectId, serverId),
		refetchInterval,
	})
	const history = useQuery({
		...proxyOnlineSeriesQuery(projectId, serverId, range),
		refetchInterval,
	})
	const previous = useQuery({
		...proxyOnlineSeriesQuery(projectId, serverId, previousRange ?? range),
		enabled: compare && previousRange !== null,
		refetchInterval,
	})
	const timestamps = history.data?.timestamps ?? []
	const values = history.data?.series?.[0]?.values ?? []
	const previousValues = previous.data?.series?.[0]?.values ?? []
	const from = Date.parse(history.data?.from ?? "") / 1000
	const to = Date.parse(history.data?.to ?? "") / 1000
	const peak = values.reduce<number | null>(
		(highest, count) =>
			Number.isFinite(count) ? Math.max(highest ?? count, count) : highest,
		null
	)
	return (
		<ServerComparison
			title="Players online"
			size="main"
			figures={[
				{
					label: "Online now",
					pending: current.isPending,
					value: figure(
						current.data?.get(serverId) ?? null,
						"number",
						0,
						locale
					),
					detail: current.error ? "Could not load." : undefined,
					warn: current.error !== null,
				},
				{
					label: "Peak online",
					pending: history.isPending,
					value: figure(peak, "number", 0, locale),
				},
			]}
			series={[
				{
					name: "Online",
					values,
					previousValues: timestamps.map(
						(_, index) => previousValues[index] ?? null
					),
				},
			]}
			timestamps={timestamps}
			bucketSeconds={bucketSecondsOf(timestamps, from, to)}
			from={from}
			to={to}
			compare={compare && previousRange !== null && previousValues.length > 0}
			decimals={0}
			locale={locale}
			pending={history.isPending}
			error={history.error}
			onRetry={() => void history.refetch()}
			emptyMessage="No player counts reported in this range."
		/>
	)
}
