import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { useState } from "react"
import {
	GamePageToolbar,
	useGameAnalyticsRefresh,
} from "@/components/games/game-page-toolbar"
import { useLocale } from "@/components/providers/locale-provider"
import type { PackPageProps } from "@/lib/games/pack-pages"
import { minecraftDomainsQuery } from "@/lib/queries/servers/domains"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/games/game-page"
import { queryKeys } from "@/lib/queries/keys"
import { useMinecraftServers } from "@/lib/queries/servers/servers"
import { shiftTimeRange } from "@/lib/format/time-range"
import {
	DomainDialog,
	DomainRemoveDialog,
} from "@/components/games/minecraft/domains/domain-dialog"
import { DomainsOverview } from "@/components/games/minecraft/domains/domains-overview"
import { PageColumn } from "@/components/games/minecraft/page-kit"
import {
	ServerSelect,
	serverOptionsOf,
} from "@/components/games/minecraft/servers/server-select"

type DomainDialogTarget =
	{ kind: "add"; host: string } | { kind: "edit"; domainId: string }

/**
 * The Domains page: the listed join domains with their new players and each domain's day 7 return,
 * plus the chart over the range. Only listed domains are recorded on joins; hosts with older history
 * that are not listed show as "Not listed" and can be added. Figures are network-wide, narrowed to one
 * server when the URL names it. Unknown figures and unsettled day 7 returns show as a dash.
 *
 * @param props the project, the page range, URL state from the route and the viewer's settings access
 */
export function DomainsPage({
	projectId,
	now,
	search,
	onSearchChange,
	canEditSettings,
}: PackPageProps) {
	const locale = useLocale()
	const queryClient = useQueryClient()
	const range = resolveGameRange(search, now)
	const refreshInterval = gameRefreshIntervalMs(search)
	const compare = search.compare === true
	const previousRange = shiftTimeRange(range, "back", new Date(now))
	const [dialogTarget, setDialogTarget] = useState<DomainDialogTarget | null>(
		null
	)
	const [removingId, setRemovingId] = useState<string | null>(null)

	const domainsQuery = useQuery(minecraftDomainsQuery(projectId))
	const { servers } = useMinecraftServers(projectId)
	const serverOptions = serverOptionsOf(servers)
	const listedDomains = domainsQuery.data ?? []
	const editedDomain =
		dialogTarget?.kind === "edit"
			? listedDomains.find((domain) => domain.id === dialogTarget.domainId)
			: undefined
	const removingDomain = listedDomains.find(
		(domain) => domain.id === removingId
	)

	const { loading: analyticsFetching, refresh: refreshAnalytics } =
		useGameAnalyticsRefresh(projectId)
	const domainsFetching =
		useIsFetching({ queryKey: queryKeys.minecraftDomains(projectId) }) > 0
	const loading = analyticsFetching || domainsFetching
	const refreshAll = () => {
		refreshAnalytics()
		void queryClient.invalidateQueries({
			queryKey: queryKeys.minecraftDomains(projectId),
		})
	}

	return (
		<PageColumn>
			<GamePageToolbar
				title="Domains"
				filters={
					<ServerSelect
						id="domains-server"
						serverId={search.server}
						options={serverOptions}
						onChange={(server) => onSearchChange({ server })}
					/>
				}
				comparable
				search={search}
				now={now}
				loading={loading}
				onRefresh={refreshAll}
				onSearchChange={onSearchChange}
			/>

			<DomainsOverview
				projectId={projectId}
				now={now}
				range={range}
				previousRange={previousRange}
				serverId={search.server}
				compare={compare}
				refetchInterval={refreshInterval}
				locale={locale}
				canEdit={canEditSettings}
				onAdd={(host) => setDialogTarget({ kind: "add", host: host ?? "" })}
				onEdit={(domainId) => setDialogTarget({ kind: "edit", domainId })}
				onRemove={setRemovingId}
			/>

			{dialogTarget?.kind === "add" && (
				<DomainDialog
					key={`add-${dialogTarget.host}`}
					projectId={projectId}
					initialHost={dialogTarget.host}
					onOpenChange={(open) => {
						if (!open) {
							setDialogTarget(null)
						}
					}}
				/>
			)}
			{editedDomain !== undefined && (
				<DomainDialog
					key={editedDomain.id}
					projectId={projectId}
					domain={editedDomain}
					onOpenChange={(open) => {
						if (!open) {
							setDialogTarget(null)
						}
					}}
				/>
			)}
			{removingDomain !== undefined && (
				<DomainRemoveDialog
					key={removingDomain.id}
					projectId={projectId}
					domain={removingDomain}
					onOpenChange={(open) => {
						if (!open) {
							setRemovingId(null)
						}
					}}
				/>
			)}
		</PageColumn>
	)
}
