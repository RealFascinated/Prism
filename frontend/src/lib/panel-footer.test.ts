import { describe, expect, test } from "bun:test"
import { panelMinSizes } from "./dashboards"
import {
	footerMinBodyHeight,
	footerVisibleClass,
	panelBodyHeight,
	showsPanelFooter,
} from "./panel-footer"

describe("panel footer", () => {
	test("shows at every panel type's minimum grid height", () => {
		for (const size of Object.values(panelMinSizes)) {
			expect(showsPanelFooter(panelBodyHeight(size.h))).toBe(true)
		}
	})

	test("hides for genuinely tiny bodies", () => {
		expect(showsPanelFooter(footerMinBodyHeight - 1)).toBe(false)
		expect(showsPanelFooter(panelBodyHeight(2))).toBe(false)
	})

	test("css class uses the same threshold", () => {
		expect(footerVisibleClass).toContain(`min-height:${footerMinBodyHeight}px`)
	})
})
