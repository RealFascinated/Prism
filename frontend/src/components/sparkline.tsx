type SparklineProps = {
	/** One value per bucket, oldest first; null is a bucket with no value and breaks the line. */
	values: readonly (number | null)[]
	/** Names the line for screen readers, such as the server and the gauge. */
	label: string
	className?: string
}

const width = 96
const height = 24

/**
 * A compact line of one series for a table cell. Fewer than two values draw nothing, so a single
 * point is never shown as a flat line; the table beside it carries the numbers.
 */
export function Sparkline({ values, label, className }: SparklineProps) {
	const present = values.filter((value): value is number => value !== null)
	if (present.length < 2) {
		return <span className={className}>–</span>
	}
	const low = Math.min(...present)
	const high = Math.max(...present)
	const span = high - low || 1
	const stepX = width / Math.max(values.length - 1, 1)
	const segments: string[] = []
	let pen = "M"
	values.forEach((value, index) => {
		if (value === null) {
			pen = "M"
			return
		}
		const x = (index * stepX).toFixed(2)
		const y = (height - ((value - low) / span) * height).toFixed(2)
		segments.push(`${pen}${x} ${y}`)
		pen = "L"
	})
	return (
		<svg
			role="img"
			aria-label={label}
			viewBox={`0 0 ${width} ${height}`}
			className={className}
			width={width}
			height={height}
		>
			<path
				d={segments.join(" ")}
				fill="none"
				stroke="currentColor"
				strokeWidth={1.5}
				vectorEffect="non-scaling-stroke"
			/>
		</svg>
	)
}
