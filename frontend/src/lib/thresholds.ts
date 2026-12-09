export const thresholdOperators = ["lt", "lte", "eq", "gte", "gt"] as const

export const thresholdColors = [
	"green",
	"yellow",
	"orange",
	"red",
	"blue",
	"purple",
	"gray",
] as const

export type ThresholdOperator = (typeof thresholdOperators)[number]
export type ThresholdColor = (typeof thresholdColors)[number]

export type Threshold = {
	op: ThresholdOperator
	value: number
	color: ThresholdColor
}

export const maxThresholds = 10

export const thresholdOperatorLabels: Record<ThresholdOperator, string> = {
	lt: "<",
	lte: "<=",
	eq: "=",
	gte: ">=",
	gt: ">",
}

/** Text colour per threshold colour, readable on both the light and the dark theme. */
export const thresholdTextClasses: Record<ThresholdColor, string> = {
	green: "text-green-600 dark:text-green-400",
	yellow: "text-yellow-600 dark:text-yellow-400",
	orange: "text-orange-600 dark:text-orange-400",
	red: "text-red-600 dark:text-red-400",
	blue: "text-blue-600 dark:text-blue-400",
	purple: "text-purple-600 dark:text-purple-400",
	gray: "text-gray-500 dark:text-gray-400",
}

/** Swatch fill per threshold colour. */
export const thresholdSwatchClasses: Record<ThresholdColor, string> = {
	green: "bg-green-500",
	yellow: "bg-yellow-500",
	orange: "bg-orange-500",
	red: "bg-red-500",
	blue: "bg-blue-500",
	purple: "bg-purple-500",
	gray: "bg-gray-400",
}

function matches(operator: ThresholdOperator, value: number, limit: number) {
	switch (operator) {
		case "lt":
			return value < limit
		case "lte":
			return value <= limit
		case "eq":
			return value === limit
		case "gte":
			return value >= limit
		case "gt":
			return value > limit
	}
}

/** The colour of the first rule the value matches; none when nothing matches or there is no value. */
export function thresholdColor(
	value: number | null,
	thresholds: readonly Threshold[] | undefined
): ThresholdColor | undefined {
	if (value === null) {
		return undefined
	}
	return thresholds?.find((rule) => matches(rule.op, value, rule.value))?.color
}

/** The text class for a value, or an empty string for the default colour. */
export function thresholdClass(
	value: number | null,
	thresholds: readonly Threshold[] | undefined
) {
	const color = thresholdColor(value, thresholds)
	return color ? thresholdTextClasses[color] : ""
}
