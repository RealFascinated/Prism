import { describe, expect, test } from "bun:test"
import { formatDefinition, revisionAuthor } from "./revisions"

describe("revisionAuthor", () => {
	test("shows the name with the email beneath it", () => {
		expect(
			revisionAuthor({ authorName: "Ada", authorEmail: "ada@example.com" })
		).toEqual({ name: "Ada", email: "ada@example.com" })
	})

	test("falls back to the email alone when there is no name", () => {
		expect(revisionAuthor({ authorEmail: "ada@example.com" })).toEqual({
			name: "ada@example.com",
			email: undefined,
		})
	})

	test("is null when the account is gone", () => {
		expect(revisionAuthor({})).toBeNull()
	})
})

describe("formatDefinition", () => {
	test("indents with two spaces", () => {
		expect(formatDefinition({ a: [1] })).toBe('{\n  "a": [\n    1\n  ]\n}')
	})

	test("renders a missing definition as null", () => {
		expect(formatDefinition(undefined)).toBe("null")
	})
})
