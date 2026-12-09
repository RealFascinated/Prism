import { expect, test } from "bun:test"
import { findBySlug, resolveOrgSlug } from "./project-lookup"

test("finds the item with the slug", () => {
	const items = [{ slug: "a" }, { slug: "b" }]
	expect(findBySlug(items, "b")).toBe(items[1])
})

test("returns undefined for an unknown or empty slug", () => {
	expect(findBySlug([{ slug: "a" }], "z")).toBeUndefined()
	expect(findBySlug([{ slug: "a" }], "")).toBeUndefined()
})

test("resolveOrgSlug prefers the URL, then a valid remembered org, then the first org", () => {
	const orgs = [{ slug: "a" }, { slug: "b" }]
	expect(resolveOrgSlug(orgs, "b", "a")).toBe("b")
	expect(resolveOrgSlug(orgs, "", "b")).toBe("b")
	expect(resolveOrgSlug(orgs, "", "gone")).toBe("a")
	expect(resolveOrgSlug(orgs, "", null)).toBe("a")
	expect(resolveOrgSlug([], "", "b")).toBe("")
})
