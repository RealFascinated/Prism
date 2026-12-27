import { describe, expect, test } from "bun:test"
import { localeFromAcceptLanguage } from "@/lib/format/locale"

describe("locale from Accept-Language", () => {
	test("takes the first tag", () => {
		expect(localeFromAcceptLanguage("de-DE,de;q=0.9,en;q=0.8")).toBe("de-DE")
		expect(localeFromAcceptLanguage("fr;q=0.5")).toBe("fr")
	})

	test("falls back to en-US", () => {
		expect(localeFromAcceptLanguage(undefined)).toBe("en-US")
		expect(localeFromAcceptLanguage("*")).toBe("en-US")
		expect(localeFromAcceptLanguage("not a locale!!")).toBe("en-US")
	})
})
