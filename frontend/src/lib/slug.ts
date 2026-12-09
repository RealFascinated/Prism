import { z } from "zod"

export const slugSchema = z
	.string()
	.min(3, "Use at least 3 characters.")
	.max(48, "Use at most 48 characters.")
	.regex(
		/^[a-z0-9]+(-[a-z0-9]+)*$/,
		"Use lowercase letters, numbers and single dashes."
	)

export const nameSchema = z
	.string()
	.trim()
	.min(1, "Enter a name.")
	.max(100, "Use at most 100 characters.")

export function slugify(name: string): string {
	return name
		.toLowerCase()
		.replace(/[^a-z0-9]+/g, "-")
		.replace(/^-+|-+$/g, "")
		.slice(0, 48)
}
