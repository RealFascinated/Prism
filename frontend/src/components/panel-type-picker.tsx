import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group"
import { type PanelType, panelTypeLabels, panelTypes } from "@/lib/dashboards"

function TimeSeriesPreview() {
	return (
		<svg viewBox="0 0 64 36" className="size-full" aria-hidden>
			<path
				d="M2 28 L12 22 L22 25 L32 12 L42 17 L52 8 L62 13 L62 34 L2 34 Z"
				className="fill-chart-1/20"
			/>
			<path
				d="M2 28 L12 22 L22 25 L32 12 L42 17 L52 8 L62 13"
				className="fill-none stroke-chart-1"
				strokeWidth="1.5"
				strokeLinejoin="round"
				strokeLinecap="round"
			/>
			<path d="M2 32 L62 32" className="stroke-border" strokeWidth="1" />
		</svg>
	)
}

function BarPreview() {
	const heights = [14, 22, 18, 28, 20, 26]
	return (
		<svg viewBox="0 0 64 36" className="size-full" aria-hidden>
			{heights.map((height, index) => (
				<rect
					key={index}
					x={4 + index * 10}
					y={34 - height}
					width="6"
					height={height}
					rx="1"
					className="fill-chart-1"
				/>
			))}
			<path d="M2 34 L62 34" className="stroke-border" strokeWidth="1" />
		</svg>
	)
}

function StatPreview() {
	return (
		<div className="flex h-full flex-col items-center justify-center gap-0.5">
			<span className="text-lg leading-none font-medium num">1,284</span>
			<span className="text-[10px] leading-none text-muted-foreground num">
				+12.5%
			</span>
		</div>
	)
}

function TablePreview() {
	return (
		<svg viewBox="0 0 64 36" className="size-full" aria-hidden>
			{[6, 14, 22, 30].map((y, index) => (
				<g key={y}>
					<rect
						x="4"
						y={y - 2}
						width={index === 0 ? 20 : 26 - index * 3}
						height="3"
						rx="1"
						className={
							index === 0 ? "fill-muted-foreground" : "fill-muted-foreground/50"
						}
					/>
					<rect
						x="46"
						y={y - 2}
						width="14"
						height="3"
						rx="1"
						className={
							index === 0 ? "fill-muted-foreground" : "fill-muted-foreground/50"
						}
					/>
					{index < 3 && (
						<path
							d={`M4 ${y + 4} L60 ${y + 4}`}
							className="stroke-border"
							strokeWidth="0.75"
						/>
					)}
				</g>
			))}
		</svg>
	)
}

function PiePreview() {
	return (
		<svg viewBox="0 0 64 36" className="size-full" aria-hidden>
			<circle
				cx="32"
				cy="18"
				r="11"
				className="fill-none stroke-chart-1"
				strokeWidth="7"
				strokeDasharray="30 70"
				pathLength="100"
			/>
			<circle
				cx="32"
				cy="18"
				r="11"
				className="fill-none stroke-chart-2"
				strokeWidth="7"
				strokeDasharray="40 60"
				strokeDashoffset="-30"
				pathLength="100"
			/>
			<circle
				cx="32"
				cy="18"
				r="11"
				className="fill-none stroke-chart-3"
				strokeWidth="7"
				strokeDasharray="30 70"
				strokeDashoffset="-70"
				pathLength="100"
			/>
		</svg>
	)
}

function HeatmapPreview() {
	const levels = [
		[0.15, 0.3, 0.6, 0.3, 0.15],
		[0.3, 0.6, 1, 0.6, 0.3],
		[0.15, 0.3, 0.6, 0.3, 0.15],
	]
	return (
		<svg viewBox="0 0 64 36" className="size-full" aria-hidden>
			{levels.flatMap((row, rowIndex) =>
				row.map((level, columnIndex) => (
					<rect
						key={`${rowIndex}-${columnIndex}`}
						x={5 + columnIndex * 11}
						y={5 + rowIndex * 10}
						width="10"
						height="9"
						rx="1"
						className="fill-chart-1"
						fillOpacity={level}
					/>
				))
			)}
		</svg>
	)
}

const previews: Record<PanelType, () => React.JSX.Element> = {
	timeseries: TimeSeriesPreview,
	bar: BarPreview,
	stat: StatPreview,
	table: TablePreview,
	pie: PiePreview,
	heatmap: HeatmapPreview,
}

type PanelTypePickerProps = {
	value: PanelType | null
	onValueChange: (type: PanelType) => void
}

/** Cards with a static sketch of each panel type; selecting one calls `onValueChange`. */
export function PanelTypePicker({
	value,
	onValueChange,
}: PanelTypePickerProps) {
	return (
		<ToggleGroup
			variant="outline"
			spacing={2}
			aria-label="Panel type"
			className="grid w-full grid-cols-2 sm:grid-cols-3"
			value={value ? [value] : []}
			onValueChange={(next) => {
				const chosen = panelTypes.find((type) => type === next[0])
				if (chosen) {
					onValueChange(chosen)
				}
			}}
		>
			{panelTypes.map((type) => {
				const Preview = previews[type]
				return (
					<ToggleGroupItem
						key={type}
						value={type}
						className="h-auto flex-col gap-2 p-2 aria-pressed:border-primary aria-pressed:bg-muted aria-pressed:ring-1 aria-pressed:ring-primary max-md:h-auto"
					>
						<span className="block h-14 w-full rounded-md bg-card p-1">
							<Preview />
						</span>
						<span className="text-[13px] font-medium">
							{panelTypeLabels[type]}
						</span>
					</ToggleGroupItem>
				)
			})}
		</ToggleGroup>
	)
}
