/** How many revisions each page of the list loads. */
export const revisionPageSize = 20

type RevisionAuthor = {
	authorName?: string
	authorEmail?: string
}

/** The author's name with their email beneath it; null once the account is deleted. */
export function revisionAuthor(
	revision: RevisionAuthor
): { name: string; email?: string } | null {
	const name = revision.authorName || revision.authorEmail
	if (!name) {
		return null
	}
	return {
		name,
		email: revision.authorName ? revision.authorEmail : undefined,
	}
}

/** The definition as indented JSON for reading. */
export function formatDefinition(definition: unknown): string {
	return JSON.stringify(definition ?? null, null, 2)
}
