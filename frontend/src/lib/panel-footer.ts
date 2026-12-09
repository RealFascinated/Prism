import { gridGap, gridRowHeight } from "@/lib/dashboards"

/** Border (2) + padding (24) + header (24) + gap (4) around the panel body in dashboard-panel.tsx. */
const panelChromeHeight = 54

/** Footer line (16) + gap (4) + room for a stat's value above it. */
export const footerMinBodyHeight = 64

/**
 * Tailwind needs the literal class, so it repeats `footerMinBodyHeight`; the test keeps them in sync.
 * The query measures the panel body, a fixed-size container, so showing the footer never changes the measurement.
 */
export const footerVisibleClass = "[@container(min-height:64px)]:flex"

/** Pixel height of the panel body for a grid height in rows. */
export function panelBodyHeight(gridHeight: number) {
	return (
		gridHeight * gridRowHeight + (gridHeight - 1) * gridGap - panelChromeHeight
	)
}

/** The footer shows unless the body is genuinely tiny; every panel at its minimum grid height shows it. */
export function showsPanelFooter(bodyHeight: number) {
	return bodyHeight >= footerMinBodyHeight
}
