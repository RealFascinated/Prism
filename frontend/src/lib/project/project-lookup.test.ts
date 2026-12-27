import { expect, test } from "bun:test"
import { resolveOrgSlug } from "@/lib/project/project-lookup"

test("resolveOrgSlug prefers the URL, then a valid remembered org, then the first org", () => {
	const orgs = [{ slug: "a" }, { slug: "b" }]
	expect(resolveOrgSlug(orgs, "b", "a")).toBe("b")
	expect(resolveOrgSlug(orgs, "", "b")).toBe("b")
	expect(resolveOrgSlug(orgs, "", "gone")).toBe("a")
	expect(resolveOrgSlug(orgs, "", null)).toBe("a")
	expect(resolveOrgSlug([], "", "b")).toBe("")
})
