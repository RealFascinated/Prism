import type { components } from "@/api/schema"
import type { ActorProfile, PlayerActivity, PlayerVisit } from "./actor-profile"

/**
 * What the activity block of a profile can say. `none` when the actor has no sessions, `building`
 * or `partial` when the retained history cannot give complete figures, and `ok` when every figure
 * is read.
 */
export type ProfileActivityState =
	components["schemas"]["ActorProfileActivity"]["status"] | "none"

/** The session figures of an actor. Each one is null when the answer does not give it. */
export type ProfileActivityFigures = {
	firstSeen: string | null
	lastSeen: string | null
	sessions: number | null
	connectedMs: number | null
	activeMs: number | null
}

/** The activity state of a profile and its figures; figures are only set when the state is `ok`. */
export type ProfileActivity = {
	state: ProfileActivityState
	figures: ProfileActivityFigures
}

/** The figures of an activity block that is not complete: every one unknown. */
const unknownFigures: ProfileActivityFigures = {
	firstSeen: null,
	lastSeen: null,
	sessions: null,
	connectedMs: null,
	activeMs: null,
}

/**
 * The activity of a profile. The figures are read only when the history is complete: an incomplete
 * block reports its state and leaves every figure unknown, never zero. Active time is unknown when
 * no session reports activity, even on a complete block.
 *
 * @param profile the profile answer
 */
export function profileActivityOf(profile: ActorProfile): ProfileActivity {
	const activity = profile.activity
	if (activity === undefined) {
		return { state: "none", figures: unknownFigures }
	}
	if (activity.status !== "ok") {
		return { state: activity.status, figures: unknownFigures }
	}
	return {
		state: "ok",
		figures: {
			firstSeen: activity.first_seen ?? null,
			lastSeen: activity.last_seen ?? null,
			sessions: activity.sessions ?? null,
			connectedMs: activity.connected_ms ?? null,
			activeMs: activity.active_ms ?? null,
		},
	}
}

/** The text of a trait with no value, or of a figure the answer does not give. */
export const unknownTraitText = "–"

/** One trait of the snapshot as text, ready to show. */
export type TraitRow = {
	key: string
	value: string
}

/**
 * The traits of a snapshot in key order. Values are untrusted client text, so each becomes plain
 * text: strings are kept as they are, objects and arrays are shown as JSON, and a null value is
 * unknown.
 *
 * @param traits the traits of the snapshot
 */
export function traitRowsOf(traits: ActorProfile["traits"]): TraitRow[] {
	return Object.keys(traits)
		.sort()
		.map((key) => ({ key, value: traitTextOf(traits[key]) }))
}

/**
 * The text of one trait value.
 *
 * @param value the trait value as the answer gives it
 */
function traitTextOf(value: unknown): string {
	if (value === null || value === undefined) {
		return unknownTraitText
	}
	if (typeof value === "string") {
		return value
	}
	if (typeof value === "object") {
		return JSON.stringify(value)
	}
	return String(value)
}

const hourMs = 3_600_000
const dayMs = 24 * hourMs

function dayStreaks(days: Iterable<number>, to: number) {
	let longest = 0
	let streak = 0
	let last: number | undefined
	for (const day of days) {
		streak = last !== undefined && last + 1 === day ? streak + 1 : 1
		longest = Math.max(longest, streak)
		last = day
	}
	const current =
		last !== undefined && last >= Math.floor((to - 1) / dayMs) - 1 ? streak : 0
	return { current, longest }
}

export function voteStreaks(dates: string[], to: string) {
	return dayStreaks(
		dates.map((date) => Date.parse(date) / dayMs),
		Date.parse(to)
	)
}

export function playtimeOf(
	activity: Pick<PlayerActivity, "from" | "to" | "hours">
) {
	const from = Date.parse(activity.from)
	const to = Date.parse(activity.to)
	const width = to - from <= 2 * dayMs ? hourMs : dayMs
	const first = Math.floor(from / width) * width
	const timestamps = Array.from(
		{ length: Math.ceil((to - first) / width) },
		(_, index) => (first + index * width) / 1000
	)
	const connected = timestamps.map(() => 0)
	const active = timestamps.map((): number | null => null)
	const weekdays = Array.from({ length: 7 }, () => Array<number>(24).fill(0))
	const days = new Set<number>()
	for (const hour of activity.hours) {
		const date = new Date(hour.start)
		const index = Math.floor((date.getTime() - first) / width)
		connected[index] += hour.connected_ms
		if (hour.active_ms != null) {
			active[index] = (active[index] ?? 0) + hour.active_ms
		}
		if (hour.connected_ms > 0) {
			days.add(Math.floor(date.getTime() / dayMs))
			weekdays[(date.getUTCDay() + 6) % 7][date.getUTCHours()] +=
				hour.connected_ms
		}
	}
	const { current, longest } = dayStreaks(days, to)
	return {
		timestamps,
		connected,
		active: active.map((value, index) => (connected[index] === 0 ? 0 : value)),
		weekdays,
		from: from / 1000,
		to: to / 1000,
		bucketSeconds: width / 1000,
		days: days.size,
		longest,
		current,
	}
}

export function visitTotals(visits: PlayerVisit[]) {
	let connected = 0
	let active: number | null = null
	let longest = 0
	let completed = 0
	let duration = 0
	for (const visit of visits) {
		connected += visit.connected_ms
		if (visit.active_ms != null) {
			active = (active ?? 0) + visit.active_ms
		}
		if (
			!visit.incomplete &&
			visit.reason !== "open" &&
			visit.reason !== "pending"
		) {
			longest = Math.max(longest, visit.connected_ms)
			completed++
			duration += visit.connected_ms
		}
	}
	return {
		connected,
		active,
		longest: completed ? longest : null,
		average: completed ? duration / completed : null,
	}
}

export function serverBreakdown(visits: PlayerVisit[]) {
	const grouped = new Map<string, PlayerVisit[]>()
	for (const visit of visits) {
		if (!visit.server) {
			continue
		}
		const group = grouped.get(visit.server) ?? []
		group.push(visit)
		grouped.set(visit.server, group)
	}
	return Array.from(grouped, ([server, rows]) => ({
		server,
		count: rows.length,
		last: rows[0].ended_at,
		...visitTotals(rows),
	})).sort((left, right) => right.connected - left.connected)
}
