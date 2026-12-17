import type {
	MinecraftVoteSite,
	MinecraftVoteSiteRequest,
	MinecraftVoteSiteUpdateRequest,
} from "./queries/vote-sites"

/** A vote site with the ID and revision the backend needs to edit or remove it. */
export type ListedVoteSite = MinecraftVoteSite & {
	id: string
	site: string
	reporter_id: string
	revision: number
}

/** What the vote site form holds, before it is normalised for the request. */
export type VoteSiteFormValues = {
	site: string
	name: string
	reporterId: string
	enabled: boolean
}

/** The field a form check failed on, with the text to show under it. */
export type VoteSiteFormErrors = {
	site?: string
	reporter?: string
}

/**
 * The service name NuVotifier reports for a vote: it starts with a letter or digit, then letters,
 * digits, spaces, dots, dashes or underscores. Votes are matched to a site by exact name, so the
 * name is stored as typed.
 */
const sitePattern = /^[A-Za-z0-9][A-Za-z0-9 ._-]{0,63}$/

/**
 * Whether a trimmed site name can match the service name NuVotifier reports.
 *
 * @param site the site name after trimming
 */
export function isVoteSiteValid(site: string): boolean {
	return sitePattern.test(site)
}

/**
 * Checks the form before the request. The site name is only checked when adding, because it cannot
 * change once the site exists; the backend decides the rest and its refusals show in the dialog.
 *
 * @param values the form's typed values
 * @param isNewSite whether the form adds a site rather than editing one
 */
export function validateVoteSiteForm(
	values: VoteSiteFormValues,
	isNewSite: boolean
): VoteSiteFormErrors {
	const errors: VoteSiteFormErrors = {}
	if (isNewSite && !isVoteSiteValid(values.site.trim())) {
		errors.site = "Use the service name from NuVotifier."
	}
	if (values.reporterId === "") {
		errors.reporter = "Pick the server that receives the votes."
	}
	return errors
}

/**
 * The body that adds a vote site.
 *
 * @param values the form's typed values
 */
export function buildVoteSiteRequest(
	values: VoteSiteFormValues
): MinecraftVoteSiteRequest {
	return {
		site: values.site.trim(),
		name: values.name.trim(),
		reporter_id: values.reporterId,
		enabled: values.enabled,
	}
}

/**
 * The body that changes a vote site. It carries the revision the form was opened from, so a save
 * over a change someone else made is refused. The site name is not sent: it cannot change.
 *
 * @param values the form's typed values
 * @param expectedRevision the revision of the site when the form opened
 */
export function buildVoteSiteUpdateRequest(
	values: VoteSiteFormValues,
	expectedRevision: number
): MinecraftVoteSiteUpdateRequest {
	return {
		name: values.name.trim(),
		reporter_id: values.reporterId,
		enabled: values.enabled,
		expected_revision: expectedRevision,
	}
}

/**
 * Whether a vote site carries the ID, site, reporter and revision that editing and removing it need.
 *
 * @param site a vote site as the backend lists it
 */
export function isListedVoteSite(
	site: MinecraftVoteSite
): site is ListedVoteSite {
	return (
		site.id !== undefined &&
		site.site !== undefined &&
		site.reporter_id !== undefined &&
		site.revision !== undefined
	)
}
