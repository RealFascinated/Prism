import { describe, expect, test } from "bun:test"
import {
	normalizeTwoFactorCode,
	twoFactorChallengeToken,
} from "@/lib/account/two-factor"

describe("twoFactorChallengeToken", () => {
	test("returns the token when a second step is required, and nothing for a normal login", () => {
		expect(
			twoFactorChallengeToken({
				twoFactorRequired: "true",
				challengeToken: "abc",
			})
		).toBe("abc")
		expect(
			twoFactorChallengeToken({
				id: "01890a5d-ac96-774b-bcce-b302099a8057",
				email: "a@b.c",
				displayName: "Ada",
				role: "USER",
			})
		).toBeUndefined()
		expect(twoFactorChallengeToken(undefined)).toBeUndefined()
	})
})

describe("normalizeTwoFactorCode", () => {
	test("strips non-digits and caps the length", () => {
		expect(normalizeTwoFactorCode("12a 34-5678")).toBe("123456")
	})
})
