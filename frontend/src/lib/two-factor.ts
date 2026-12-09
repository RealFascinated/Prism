import type { components } from "@/api/schema"

export const TWO_FACTOR_CODE_LENGTH = 6

type LoginResponse =
	| components["schemas"]["UserResponse"]
	| components["schemas"]["TwoFactorChallengeResponse"]

/** The challenge token when the password was right but a second step is needed; undefined once the session started. */
export function twoFactorChallengeToken(
	body: LoginResponse | undefined
): string | undefined {
	if (body && "twoFactorRequired" in body) {
		return body.challengeToken
	}
	return undefined
}

/** Keeps only digits, up to the code length, so pasted codes like "123 456" work. */
export function normalizeTwoFactorCode(input: string): string {
	return input.replace(/\D/g, "").slice(0, TWO_FACTOR_CODE_LENGTH)
}

export function isCompleteTwoFactorCode(code: string): boolean {
	return code.length === TWO_FACTOR_CODE_LENGTH
}

/** One code per line, as shown on screen and copied. */
export function recoveryCodesText(codes: string[]): string {
	return codes.join("\n")
}

/** The contents of the downloaded recovery codes file. */
export function recoveryCodesFileText(codes: string[]): string {
	return [
		"Prism recovery codes",
		"Each code works once. Keep them somewhere safe.",
		"",
		...codes,
		"",
	].join("\n")
}

export const recoveryCodesFileName = "prism-recovery-codes.txt"
