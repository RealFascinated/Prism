import {
	CalendarIcon,
	CheckIcon,
	ChevronDownIcon,
	ChevronLeftIcon,
	ChevronRightIcon,
	ClockIcon,
	SearchIcon,
	ZoomOutIcon,
} from "lucide-react"
import { useState } from "react"
import { useLocale } from "@/components/providers/locale-provider"
import { ButtonGroup } from "@/components/ui/button-group"
import { Button } from "@/components/ui/button"
import { Calendar } from "@/components/ui/calendar"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import {
	Popover,
	PopoverContent,
	PopoverTrigger,
} from "@/components/ui/popover"
import {
	findQuickRange,
	fromCalendarDay,
	formatTimeRange,
	hasErrors,
	parseTimePoint,
	quickRanges,
	toCalendarDay,
	shiftTimeRange,
	type TimeRange,
	toInputText,
	toStoredPoint,
	formatUtcInput,
	validateTimeRange,
	zoomOutTimeRange,
} from "@/lib/format/time-range"
import { cn } from "cn"

type TimeRangePickerProps = {
	range: TimeRange
	onChange: (range: TimeRange) => void
	/** Hide the shift back/forward and zoom-out buttons, leaving only the range selector. */
	selectorOnly?: boolean
}

/** Range label joined with back/forward buttons, and a popover to pick quick or custom ranges or zoom out. */
export function TimeRangePicker({
	range,
	onChange,
	selectorOnly = false,
}: TimeRangePickerProps) {
	const [open, setOpen] = useState(false)
	const locale = useLocale()
	const now = new Date()
	const rangeLabel = formatTimeRange(range, now, locale)
	const canShiftForward = shiftTimeRange(range, "forward", now) !== null
	const canZoomOut = zoomOutTimeRange(range, now) !== null

	const apply = (next: TimeRange | null) => {
		if (next) {
			onChange(next)
		}
	}

	const selector = (
		<Popover open={open} onOpenChange={setOpen}>
			<PopoverTrigger
				render={
					<Button
						variant="outline"
						aria-label={`Choose time range: ${rangeLabel}`}
						className="max-w-56 min-w-0 gap-1.5 px-2.5"
					/>
				}
			>
				<ClockIcon className="text-muted-foreground" />
				<span className="truncate num">{rangeLabel}</span>
				<ChevronDownIcon className="text-muted-foreground" />
			</PopoverTrigger>
			<PopoverContent
				align="end"
				className="w-160 max-w-[calc(100vw-1.5rem)] gap-0 rounded-lg p-0"
			>
				<PickerBody
					range={range}
					onApply={(next) => {
						onChange(next)
						setOpen(false)
					}}
				/>
			</PopoverContent>
		</Popover>
	)

	if (selectorOnly) {
		return selector
	}

	return (
		<div className="flex items-center gap-1.5">
			<ButtonGroup>
				<Button
					variant="outline"
					size="icon"
					aria-label="Shift time range back"
					onClick={() => apply(shiftTimeRange(range, "back", new Date()))}
				>
					<ChevronLeftIcon />
				</Button>
				{selector}
				<Button
					variant="outline"
					size="icon"
					aria-label="Shift time range forward"
					disabled={!canShiftForward}
					onClick={() => apply(shiftTimeRange(range, "forward", new Date()))}
				>
					<ChevronRightIcon />
				</Button>
			</ButtonGroup>
			<Button
				variant="outline"
				size="icon"
				aria-label="Zoom out time range"
				className="max-sm:hidden"
				disabled={!canZoomOut}
				onClick={() => apply(zoomOutTimeRange(range, new Date()))}
			>
				<ZoomOutIcon />
			</Button>
		</div>
	)
}

type PickerBodyProps = {
	range: TimeRange
	onApply: (range: TimeRange) => void
}

function PickerBody({ range, onApply }: PickerBodyProps) {
	const [now] = useState(() => new Date())
	const [fromText, setFromText] = useState(() => toInputText(range.from, now))
	const [toText, setToText] = useState(() => toInputText(range.to, now))
	const [search, setSearch] = useState("")

	const errors = validateTimeRange({ from: fromText, to: toText }, new Date())
	const selected = findQuickRange(range)
	const visibleRanges = quickRanges.filter((quick) =>
		quick.label.toLowerCase().includes(search.trim().toLowerCase())
	)

	const applyCustom = () => {
		const current = new Date()
		const customRange = { from: fromText, to: toText }
		if (hasErrors(validateTimeRange(customRange, current))) {
			return
		}
		onApply({
			from: toStoredPoint(fromText, current),
			to: toStoredPoint(toText, current),
		})
	}

	return (
		<div className="flex flex-col">
			<div className="grid grid-cols-1 sm:grid-cols-[1fr_15rem]">
				<form
					className="flex flex-col gap-3 p-4"
					onSubmit={(event) => {
						event.preventDefault()
						applyCustom()
					}}
				>
					<h3 className="text-[13px] font-medium">Absolute time range</h3>
					<PointField
						label="From"
						value={fromText}
						onChange={setFromText}
						error={errors.from}
					/>
					<PointField
						label="To"
						value={toText}
						onChange={setToText}
						error={errors.to}
					/>
					{errors.range && (
						<p role="alert" className="text-xs text-destructive">
							{errors.range}
						</p>
					)}
					<Button
						type="submit"
						size="sm"
						className="w-fit"
						disabled={hasErrors(errors)}
					>
						Apply time range
					</Button>
				</form>
				<div className="flex min-h-0 flex-col gap-2 border-t p-4 sm:border-t-0 sm:border-l">
					<div className="relative">
						<SearchIcon className="pointer-events-none absolute top-1/2 left-2 size-3.5 -translate-y-1/2 text-muted-foreground" />
						<Input
							aria-label="Search quick ranges"
							placeholder="Search quick ranges"
							value={search}
							onChange={(event) => setSearch(event.target.value)}
							className="pl-7"
						/>
					</div>
					<ul className="-mx-1 flex max-h-64 flex-col overflow-y-auto">
						{visibleRanges.map((quick) => {
							const active = quick === selected
							return (
								<li key={quick.label}>
									<button
										type="button"
										aria-current={active}
										className={cn(
											"flex w-full items-center justify-between gap-2 rounded-md px-2 py-1.5 text-left text-[13px] transition-colors hover:bg-muted max-md:min-h-10",
											active && "bg-muted font-medium"
										)}
										onClick={() => onApply({ from: quick.from, to: quick.to })}
									>
										{quick.label}
										{active && <CheckIcon className="size-3.5" />}
									</button>
								</li>
							)
						})}
						{visibleRanges.length === 0 && (
							<li className="px-2 py-1.5 text-[13px] text-muted-foreground">
								No matching ranges
							</li>
						)}
					</ul>
				</div>
			</div>
			<div className="flex items-center justify-between gap-2 border-t px-4 py-2 text-xs text-muted-foreground">
				<span className="flex items-center gap-1.5">
					<ClockIcon className="size-3.5" />
					Time zone
				</span>
				<span className="num">UTC</span>
			</div>
		</div>
	)
}

type PointFieldProps = {
	label: string
	value: string
	onChange: (value: string) => void
	error: string | undefined
}

function PointField({ label, value, onChange, error }: PointFieldProps) {
	const [calendarOpen, setCalendarOpen] = useState(false)
	const inputId = `time-range-${label.toLowerCase()}`
	const parsed = parseTimePoint(value, new Date())

	return (
		<div className="flex flex-col gap-1.5">
			<Label htmlFor={inputId}>{label}</Label>
			<div className="flex items-center gap-1.5">
				<Input
					id={inputId}
					value={value}
					onChange={(event) => onChange(event.target.value)}
					aria-invalid={!!error}
					autoComplete="off"
					spellCheck={false}
					className="num"
				/>
				<Popover open={calendarOpen} onOpenChange={setCalendarOpen}>
					<PopoverTrigger
						render={
							<Button
								variant="outline"
								size="icon"
								aria-label={`Pick ${label.toLowerCase()} date`}
								className="shrink-0"
							/>
						}
					>
						<CalendarIcon />
					</PopoverTrigger>
					<PopoverContent align="start" className="w-auto gap-0 rounded-lg p-0">
						<Calendar
							mode="single"
							selected={parsed ? toCalendarDay(parsed) : undefined}
							defaultMonth={parsed ? toCalendarDay(parsed) : undefined}
							disabled={{ after: new Date() }}
							onSelect={(date) => {
								if (!date) {
									return
								}
								const defaultHour = label === "To" ? 23 : 0
								const defaultMinute = label === "To" ? 59 : 0
								const picked = fromCalendarDay(
									date,
									parsed ? parsed.getUTCHours() : defaultHour,
									parsed ? parsed.getUTCMinutes() : defaultMinute
								)
								const latest = new Date()
								onChange(formatUtcInput(picked > latest ? latest : picked))
								setCalendarOpen(false)
							}}
						/>
					</PopoverContent>
				</Popover>
			</div>
			{error && (
				<p role="alert" className="text-xs text-destructive">
					{error}
				</p>
			)}
		</div>
	)
}
