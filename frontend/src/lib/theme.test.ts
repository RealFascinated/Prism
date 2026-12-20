import { expect, test } from "bun:test"
import { syncTheme } from "./theme"

test("regression: system dark stays dark through hydration until the OS changes", () => {
	const preference = Object.assign(new EventTarget(), { matches: true })
	const applied: string[] = []
	const unsubscribe = syncTheme("system", preference, (theme) =>
		applied.push(theme)
	)
	preference.matches = false
	preference.dispatchEvent(new Event("change"))
	unsubscribe?.()

	expect(applied).toEqual(["dark", "light"])
})
