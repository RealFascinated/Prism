import { describe, expect, test } from "bun:test"
import {
	isCompleteTwoFactorCode,
	normalizeTwoFactorCode,
	twoFactorChallengeToken,
} from "./two-factor"

describe("twoFactorChallengeToken", () => {
	test("returns the token when a second step is required", () => {
		expect(
			twoFactorChallengeToken({
				twoFactorRequired: "true",
				challengeToken: "abc",
			})
		).toBe("abc")
	})

	test("returns nothing for a normal login", () => {
		expect(twoFactorChallengeToken({ email: "a@b.c" })).toBeUndefined()
		expect(twoFactorChallengeToken(undefined)).toBeUndefined()
	})
})

describe("normalizeTwoFactorCode", () => {
	test("strips non-digits and caps the length", () => {
		expect(normalizeTwoFactorCode("12a 34-5678")).toBe("123456")
	})

	test("knows when a code is complete", () => {
		expect(isCompleteTwoFactorCode("12345")).toBe(false)
		expect(isCompleteTwoFactorCode("123456")).toBe(true)
	})
})
