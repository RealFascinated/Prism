import type { ReactNode } from "react"
import { useIsFetching, useQuery, useQueryClient } from "@tanstack/react-query"
import { EmptyState } from "@/components/empty-state"
import { GamePageToolbar } from "@/components/game-page-toolbar"
import { GameQueryState } from "@/components/game-query-state"
import { Timestamp } from "@/components/timestamp"
import { useLocale } from "@/components/locale-provider"
import { ApiError } from "@/lib/api-error"
import type { PackPageProps } from "@/lib/pack-pages"
import {
	actorProfileQuery,
	type ActorProfile,
} from "@/lib/queries/actor-profile"
import {
	gameRefreshIntervalMs,
	resolveGameRange,
} from "@/lib/queries/game-page"
import { playerKind } from "@/lib/queries/players"
import {
	profileActivityOf,
	traitRowsOf,
	type ProfileActivityState,
} from "@/lib/queries/profile-activity"
import { resolveAt } from "@/lib/queries/server-analytics"
import {
	Facts,
	figure,
	ListPanel,
	PageColumn,
	PanelGrid,
	processingMessage,
} from "./page-kit"

/** The text of a figure the answer does not give. */
const unknownValueText = "–"

/** The API code of a player with no retained profile in the project. */
const profileNotFoundCode = "actor_profile_not_found"

/** The note under the activity figures for each incomplete activity state. */
const incompleteActivityNotes: Partial<Record<ProfileActivityState, string>> = {
	building: processingMessage,
	partial:
		"Some of this player's history is missing, so these figures are incomplete.",
}

/** The text of the activity block when the player has no sessions. */
const noActivityMessage = "No sessions in the retained history."

/** The props of the player profile page: the page's shared props and the player the route names. */
export type ActorProfilePageProps = Pick<
	PackPageProps,
	"projectId" | "now" | "search" | "onSearchChange"
> & {
	actorId: string
}

/**
 * The player profile page: one player's traits as of the page's time, and its session activity. The
 * time control's end is the as-of instant, so a past end shows the snapshot known then; a range ending
 * now follows the newest snapshot.
 *
 * @param props the project, the page range and URL state, and the player the route names
 */
export function ActorProfilePage({
	projectId,
	now,
	search,
	onSearchChange,
	actorId,
}: ActorProfilePageProps) {
	const locale = useLocale()
	const queryClient = useQueryClient()
	const range = resolveGameRange(search, now)
	const asOf =
		range.to === "now"
			? undefined
			: resolveAt(range, new Date(now)).to.toISOString()
	const query = useQuery({
		...actorProfileQuery(projectId, playerKind, actorId, asOf),
		refetchInterval: gameRefreshIntervalMs(search),
	})
	const profileKey = ["projects", projectId, "actor-profile"] as const
	const loading = useIsFetching({ queryKey: profileKey }) > 0
	const notFound =
		query.error instanceof ApiError && query.error.code === profileNotFoundCode

	return (
		<PageColumn>
			<GamePageToolbar
				title="Player profile"
				search={search}
				now={now}
				loading={loading}
				onRefresh={() =>
					void queryClient.invalidateQueries({ queryKey: profileKey })
				}
				onSearchChange={onSearchChange}
			/>
			{notFound ? (
				<EmptyState title="No profile for this player." />
			) : (
				<GameQueryState
					pending={query.isPending}
					error={query.error}
					onRetry={() => void query.refetch()}
					empty={false}
				>
					{query.data && <ProfileBody profile={query.data} locale={locale} />}
				</GameQueryState>
			)}
		</PageColumn>
	)
}

/**
 * A session time as a relative timestamp, or a dash when the answer does not give it.
 *
 * @param value the instant as ISO-8601, or null when unknown
 */
function timeValue(value: string | null): ReactNode {
	return value === null ? unknownValueText : <Timestamp value={value} />
}

/**
 * The profile's panels: the activity figures on the left, the traits of the snapshot on the right.
 *
 * @param props.profile the profile answer
 * @param props.locale the page locale, for figures and dates
 */
function ProfileBody({
	profile,
	locale,
}: {
	profile: ActorProfile
	locale: string
}) {
	const activity = profileActivityOf(profile)
	const { figures } = activity
	const incompleteNote = incompleteActivityNotes[activity.state]
	const activityItems = [
		{
			label: "First seen",
			value: timeValue(figures.firstSeen),
		},
		{
			label: "Last seen",
			value: timeValue(figures.lastSeen),
		},
		{ label: "Sessions", value: figure(figures.sessions, "number", 0, locale) },
		{
			label: "Connected",
			value: figure(figures.connectedMs, "duration_ms", 0, locale),
		},
		{
			label: "Active",
			value: figure(figures.activeMs, "duration_ms", 0, locale),
		},
	]
	const traitItems = traitRowsOf(profile.traits).map((trait) => ({
		label: trait.key,
		value: trait.value,
	}))
	return (
		<PanelGrid columns={2}>
			<ListPanel title="Activity">
				{activity.state === "none" ? (
					<p className="text-sm text-muted-foreground">{noActivityMessage}</p>
				) : (
					<Facts items={activityItems} />
				)}
				{incompleteNote && (
					<p className="mt-3 text-sm text-muted-foreground">{incompleteNote}</p>
				)}
			</ListPanel>
			<ListPanel title="Traits">
				<Facts
					items={[
						{
							label: "Snapshot",
							value: <Timestamp value={profile.observed_at} />,
						},
						...traitItems,
					]}
				/>
			</ListPanel>
		</PanelGrid>
	)
}
