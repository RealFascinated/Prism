import {
	type Control,
	Controller,
	type FieldError as FieldErrorValue,
	useWatch,
} from "react-hook-form"
import { useLocale } from "@/components/locale-provider"
import { FieldError } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import {
	Select,
	SelectContent,
	SelectGroup,
	SelectItem,
	SelectLabel,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select"
import { formatGroups, formatLabels, formatValue } from "@/lib/formats"
import {
	defaultFormatChoice,
	type FormatChoice,
	type PanelFormValues,
} from "@/lib/panel-form"

const sampleValue = 1234.5678

type FormatSelectProps = {
	value: FormatChoice
	onValueChange: (value: FormatChoice) => void
	defaultLabel: string
	"aria-label": string
	id?: string
}

/** The format list grouped like Grafana, plus a choice that leaves the format unset. */
export function FormatSelect({
	value,
	onValueChange,
	defaultLabel,
	"aria-label": ariaLabel,
	id,
}: FormatSelectProps) {
	return (
		<Select value={value} onValueChange={(next) => next && onValueChange(next)}>
			<SelectTrigger id={id} aria-label={ariaLabel} className="w-full">
				<SelectValue>
					{(chosen: FormatChoice) =>
						chosen === defaultFormatChoice ? defaultLabel : formatLabels[chosen]
					}
				</SelectValue>
			</SelectTrigger>
			<SelectContent>
				<SelectItem value={defaultFormatChoice}>{defaultLabel}</SelectItem>
				{formatGroups.map((group) => (
					<SelectGroup key={group.label}>
						<SelectLabel>{group.label}</SelectLabel>
						{group.formats.map((format) => (
							<SelectItem key={format} value={format}>
								{formatLabels[format]}
							</SelectItem>
						))}
					</SelectGroup>
				))}
			</SelectContent>
		</Select>
	)
}

type FormatPreviewProps = {
	format: FormatChoice
	decimals: string
}

/** A sample number shown the way the chosen format and decimals would show it. */
export function FormatPreview({ format, decimals }: FormatPreviewProps) {
	const locale = useLocale()
	const digits = decimals === "" ? undefined : Number(decimals)
	const valid = digits === undefined || Number.isInteger(digits)
	return (
		<span className="text-xs text-muted-foreground num">
			{valid
				? `${sampleValue} → ${formatValue(
						sampleValue,
						format === defaultFormatChoice ? "number" : format,
						digits,
						locale
					)}`
				: ""}
		</span>
	)
}

type FormatFieldsProps = {
	control: Control<PanelFormValues>
	/** Form path prefix of the format and decimals fields: "" for the panel, `metrics.0.` for a column. */
	prefix: "" | `metrics.${number}.`
	defaultLabel: string
	ariaPrefix: string
	error: FieldErrorValue | undefined
}

/** Format select, decimals input and a live preview. */
export function FormatFields({
	control,
	prefix,
	defaultLabel,
	ariaPrefix,
	error,
}: FormatFieldsProps) {
	const formatName = `${prefix}format` as "format"
	const decimalsName = `${prefix}decimals` as "decimals"
	const format = useWatch({ control, name: formatName })
	const decimals = useWatch({ control, name: decimalsName })
	return (
		<div className="flex flex-col gap-1.5">
			<div className="grid grid-cols-[1fr_6rem] gap-2">
				<Controller
					control={control}
					name={formatName}
					render={({ field }) => (
						<FormatSelect
							aria-label={`${ariaPrefix} format`}
							value={field.value}
							onValueChange={field.onChange}
							defaultLabel={defaultLabel}
						/>
					)}
				/>
				<Controller
					control={control}
					name={decimalsName}
					render={({ field }) => (
						<Input
							aria-label={`${ariaPrefix} decimals`}
							placeholder="Decimals"
							inputMode="numeric"
							autoComplete="off"
							aria-invalid={!!error}
							value={field.value}
							onChange={field.onChange}
						/>
					)}
				/>
			</div>
			<FieldError errors={[error]} />
			<FormatPreview format={format} decimals={decimals} />
		</div>
	)
}
