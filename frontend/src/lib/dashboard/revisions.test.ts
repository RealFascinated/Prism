import { describe, expect, test } from "bun:test"
import { revisionAuthor } from "@/lib/dashboard/revisions"

type Author = Parameters<typeof revisionAuthor>[0]
type RevisionAuthor = ReturnType<typeof revisionAuthor>

describe("revisionAuthor", () => {
	test.each<[Author, RevisionAuthor]>([
		[
			{ authorName: "Ada", authorEmail: "ada@example.com" },
			{ name: "Ada", email: "ada@example.com" },
		],
		[
			{ authorEmail: "ada@example.com" },
			{ name: "ada@example.com", email: undefined },
		],
		[{}, null],
	])(
		"shows the name with the email beneath, falls back to the email, and is null when the account is gone (%#)",
		(author, expected) => {
			expect(revisionAuthor(author)).toEqual(expected)
		}
	)
})
