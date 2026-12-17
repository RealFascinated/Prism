import type { components } from "@/api/schema"
import type { ActorProfile } from "./actor-profile"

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
