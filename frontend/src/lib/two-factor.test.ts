import { describe, expect, test } from "bun:test"
import {
	isCompleteTwoFactorCode,
	normalizeTwoFactorCode,
	recoveryCodesFileText,
	recoveryCodesText,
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

describe("recovery codes text", () => {
	const codes = ["aaaa-bbbb", "cccc-dddd"]

	test("lists one code per line", () => {
		expect(recoveryCodesText(codes)).toBe("aaaa-bbbb\ncccc-dddd")
	})

	test("file contains every code", () => {
		const text = recoveryCodesFileText(codes)
		expect(text).toContain("aaaa-bbbb\ncccc-dddd\n")
		expect(text.startsWith("Prism recovery codes")).toBe(true)
	})
})
