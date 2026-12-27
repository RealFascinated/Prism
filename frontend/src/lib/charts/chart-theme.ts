import type { ECharts } from "echarts/core"

/**
 * The app's font by name: a canvas cannot resolve `inherit` or CSS variables and then ignores the
 * font size as well. Keep it in step with `--font-sans` in `styles.css`.
 */
export const chartFontFamily = '"IBM Plex Sans Variable", sans-serif'

type Rgb = { red: number; green: number; blue: number }

let colorCanvasContext: CanvasRenderingContext2D | null | undefined

/**
 * Resolves any CSS color (including the `oklch()` shadcn tokens, which ECharts
 * cannot parse) to RGB by letting the browser paint it.
 */
function resolveColor(cssColor: string): Rgb {
	colorCanvasContext ??= document
		.createElement("canvas")
		.getContext("2d", { willReadFrequently: true })
	if (!colorCanvasContext) {
		return { red: 136, green: 136, blue: 136 }
	}
	colorCanvasContext.clearRect(0, 0, 1, 1)
	colorCanvasContext.fillStyle = "#888"
	colorCanvasContext.fillStyle = cssColor
	colorCanvasContext.fillRect(0, 0, 1, 1)
	const [red, green, blue] = colorCanvasContext.getImageData(0, 0, 1, 1).data
	return { red, green, blue }
}

export function rgba(color: Rgb, alpha = 1): string {
	return `rgba(${color.red}, ${color.green}, ${color.blue}, ${alpha})`
}

/**
 * Reads the four theme tokens every chart paints with, at call time so they follow the active theme.
 * `border` stays RGB so callers can set its alpha.
 */
export function readChartColors() {
	return {
		foreground: rgba(readToken("--foreground")),
		muted: rgba(readToken("--muted-foreground")),
		border: readToken("--border"),
		card: rgba(readToken("--card")),
	}
}

/**
 * The tooltip box of an ECharts chart with no padding, background, border or shadow, so the tooltip
 * HTML draws its own card.
 */
export function transparentTooltipShell() {
	return {
		padding: 0,
		backgroundColor: "transparent",
		borderWidth: 0,
		extraCssText: "box-shadow: none;",
	}
}

const tokenCache = new Map<string, Rgb>()

/**
 * Reads a theme token as RGB. Resolving paints a pixel and reads it back, so the result is
 * kept until `resetThemeCache` is called.
 */
export function readToken(name: string): Rgb {
	let color = tokenCache.get(name)
	if (!color) {
		const value = getComputedStyle(document.documentElement)
			.getPropertyValue(name)
			.trim()
		color = resolveColor(value || "#888")
		tokenCache.set(name, color)
	}
	return color
}

/** Forgets the cached tokens; call it when the active theme changes. */
export function resetThemeCache() {
	tokenCache.clear()
}

function toHsl({ red, green, blue }: Rgb) {
	const r = red / 255
	const g = green / 255
	const b = blue / 255
	const max = Math.max(r, g, b)
	const min = Math.min(r, g, b)
	const lightness = (max + min) / 2
	const delta = max - min
	if (delta === 0) {
		return { hue: 0, saturation: 0, lightness }
	}
	const saturation = delta / (1 - Math.abs(2 * lightness - 1))
	let hue: number
	if (max === r) {
		hue = ((g - b) / delta) % 6
	} else if (max === g) {
		hue = (b - r) / delta + 2
	} else {
		hue = (r - g) / delta + 4
	}
	return { hue: (hue * 60 + 360) % 360, saturation, lightness }
}

function fromHsl(hue: number, saturation: number, lightness: number): Rgb {
	const chroma = (1 - Math.abs(2 * lightness - 1)) * saturation
	const x = chroma * (1 - Math.abs(((hue / 60) % 2) - 1))
	const offset = lightness - chroma / 2
	const sector = Math.floor(hue / 60) % 6
	const [r, g, b] = [
		[chroma, x, 0],
		[x, chroma, 0],
		[0, chroma, x],
		[0, x, chroma],
		[x, 0, chroma],
		[chroma, 0, x],
	][sector]
	return {
		red: Math.round((r + offset) * 255),
		green: Math.round((g + offset) * 255),
		blue: Math.round((b + offset) * 255),
	}
}

/**
 * Series colors from `--chart-1..5`; further series reuse the palette with the
 * hue rotated and the lightness alternated so neighbours stay distinguishable.
 */
export function seriesPalette(count: number): Rgb[] {
	const base = [1, 2, 3, 4, 5].map((index) => readToken(`--chart-${index}`))
	return Array.from({ length: count }, (_, index) => {
		const source = base[index % base.length]
		const round = Math.floor(index / base.length)
		if (round === 0) {
			return source
		}
		const { hue, saturation, lightness } = toHsl(source)
		const shiftedLightness = Math.min(
			0.8,
			Math.max(0.3, lightness + (round % 2 === 1 ? 0.12 : -0.12))
		)
		return fromHsl((hue + round * 37) % 360, saturation, shiftedLightness)
	})
}

export function escapeHtml(text: string): string {
	return text
		.replaceAll("&", "&amp;")
		.replaceAll("<", "&lt;")
		.replaceAll(">", "&gt;")
		.replaceAll('"', "&quot;")
}

/**
 * The shared legend option for every chart: large rounded swatches with
 * high-contrast labels on `placement`'s side of the plot. A legend with more
 * entries than fit pages (top, bottom) or scrolls (right) instead of clipping.
 * Reads theme tokens at call time so it matches the active light or dark theme.
 */
export function buildLegendOption(
	show: boolean,
	placement: "top" | "bottom" | "right" = "top"
) {
	const foreground = rgba(readToken("--foreground"))
	const border = rgba(readToken("--border"))
	const inactive = rgba(readToken("--muted-foreground"), 0.55)
	return {
		show,
		type: "scroll" as const,
		...(placement === "right"
			? {
					orient: "vertical" as const,
					left: "auto",
					right: 0,
					top: 0,
					bottom: 0,
				}
			: placement === "bottom"
				? { top: "auto", bottom: 0, left: "center" }
				: { top: 0, left: "center" }),
		icon: "roundRect",
		itemWidth: legendSwatchSize,
		itemHeight: legendSwatchSize,
		itemGap: legendItemGap,
		itemStyle: { borderRadius: 3 },
		textStyle: {
			color: foreground,
			fontFamily: chartFontFamily,
			fontSize: 12,
			lineHeight: 14,
			padding: [0, 0, 0, legendLabelGap],
			verticalAlign: "middle" as const,
			...(placement === "right"
				? { width: legendLabelWidth, overflow: "truncate" as const }
				: {}),
		},
		tooltip: { show: false },
		pageTextStyle: { color: foreground },
		pageIconColor: foreground,
		pageIconInactiveColor: border,
		inactiveColor: inactive,
		inactiveBorderColor: inactive,
	}
}

/**
 * Draws a line through the text with U+0336 on every character; ECharts text
 * has no text-decoration, so this is the only way to strike a legend label.
 */
function strikeThrough(text: string): string {
	return Array.from(text, (character) => `${character}\u0336`).join("")
}

/**
 * Strikes the labels of toggled-off legend items. ECharts passes only the
 * name to a legend formatter, so the selection from each `legendselectchanged`
 * event is captured and the formatter re-applied. Charts re-set their option
 * with `notMerge`, which also resets the selection, so no state outlives that.
 */
export function bindLegendStrikethrough(chart: ECharts) {
	chart.on("legendselectchanged", (params) => {
		const { selected } = params as { selected: Record<string, boolean> }
		chart.setOption({
			legend: {
				formatter: (name: string) =>
					selected[name] === false ? strikeThrough(name) : name,
			},
		})
	})
}

/** Size in px of a legend swatch, and the gaps between swatch and label and between entries. */
const legendSwatchSize = 12
const legendLabelGap = 3
const legendItemGap = 10

/** Widest label of a right legend before it is cut off with an ellipsis. */
const legendLabelWidth = 130

/** Vertical space in px a top or bottom legend occupies; the plot stops short of it. */
export const legendHeight = 28

/** Horizontal space in px a right legend occupies (swatch, label, paging arrows); the plot stops short of it. */
export const legendRightWidth =
	legendSwatchSize + legendLabelGap + 5 + legendLabelWidth + 20

/**
 * Extra space in px between a chart's plot (axis labels included) and the panel
 * body edge. Zero keeps axis labels flush with the panel title's left edge,
 * which already sits inside the card padding.
 */
export const chartGridInset = 0
