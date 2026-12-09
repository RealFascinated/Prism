import { describe, expect, test } from "bun:test"
import {
	isReturnPath,
	isSessionExpired,
	loginSearchSchema,
	loginUrl,
	tokenSearchSchema,
} from "./session"

describe("isSessionExpired", () => {
	test("a 401 from a data endpoint means the session ended", () => {
		expect(isSessionExpired(401, "/api/v1/orgs")).toBe(true)
	})

	test("other statuses never do", () => {
		expect(isSessionExpired(403, "/api/v1/orgs")).toBe(false)
		expect(isSessionExpired(200, "/api/v1/orgs")).toBe(false)
	})

	test("auth and setup endpoints handle their own 401", () => {
		expect(isSessionExpired(401, "/api/v1/auth/login")).toBe(false)
		expect(isSessionExpired(401, "/api/v1/auth/me")).toBe(false)
		expect(isSessionExpired(401, "/api/v1/setup")).toBe(false)
		expect(isSessionExpired(401, "/api/v1/setup/status")).toBe(false)
	})

	test("matches whole path segments only", () => {
		expect(isSessionExpired(401, "/api/v1/authors")).toBe(true)
		expect(isSessionExpired(401, "/api/v1/setups")).toBe(true)
	})
})

describe("return paths", () => {
	test("accepts site paths and rejects anything that leaves the site", () => {
		expect(isReturnPath("/acme/web?from=now-7d")).toBe(true)
		expect(isReturnPath("//evil.example")).toBe(false)
		expect(isReturnPath("https://evil.example")).toBe(false)
		expect(isReturnPath("/\\evil.example")).toBe(false)
		expect(isReturnPath("/\t/evil.example")).toBe(false)
		expect(isReturnPath("/\n/evil.example")).toBe(false)
		expect(isReturnPath("/\r/evil.example")).toBe(false)
		expect(isReturnPath("/\u0000/evil.example")).toBe(false)
		expect(isReturnPath("/ /evil.example")).toBe(false)
		expect(isReturnPath("/\u00a0/evil.example")).toBe(false)
		expect(isReturnPath("javascript:alert(1)")).toBe(false)
		expect(isReturnPath("evil.example")).toBe(false)
		expect(isReturnPath("")).toBe(false)
	})

	test("builds the login url with the encoded path", () => {
		expect(loginUrl("/acme/web?from=now-7d")).toBe(
			"/login?redirect=%2Facme%2Fweb%3Ffrom%3Dnow-7d"
		)
		expect(loginUrl("/")).toBe("/login")
		expect(loginUrl("//evil.example")).toBe("/login")
	})

	test("drops an unsafe redirect param instead of failing the page", () => {
		expect(loginSearchSchema.parse({ redirect: "//evil.example" })).toEqual({
			redirect: undefined,
		})
		expect(loginSearchSchema.parse({ redirect: "/acme" })).toEqual({
			redirect: "/acme",
		})
	})
})

describe("login notice", () => {
	test("keeps the known notice and drops anything else", () => {
		expect(loginSearchSchema.parse({ notice: "password-reset" }).notice).toBe(
			"password-reset"
		)
		expect(loginSearchSchema.parse({ notice: "other" }).notice).toBeUndefined()
	})
})

describe("token search params", () => {
	test("accepts a token and trims it", () => {
		expect(tokenSearchSchema.parse({ token: " abc " })).toEqual({
			token: "abc",
		})
	})

	test("drops a missing, empty, oversized or non-string token", () => {
		expect(tokenSearchSchema.parse({}).token).toBeUndefined()
		expect(tokenSearchSchema.parse({ token: "" }).token).toBeUndefined()
		expect(
			tokenSearchSchema.parse({ token: "a".repeat(513) }).token
		).toBeUndefined()
		expect(tokenSearchSchema.parse({ token: { a: 1 } }).token).toBeUndefined()
	})
})
