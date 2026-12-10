import { useMemo } from "react"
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
	Combobox,
	ComboboxCollection,
	ComboboxContent,
	ComboboxEmpty,
	ComboboxGroup,
	ComboboxInput,
	ComboboxItem,
	ComboboxLabel,
	ComboboxList,
} from "@/components/ui/combobox"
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

type FormatItem = { value: FormatChoice; label: string }
type FormatItemGroup = { value: string; items: FormatItem[] }

/** The searchable format list grouped like Grafana, plus a choice that leaves the format unset. */
export function FormatSelect({
	value,
	onValueChange,
	defaultLabel,
	"aria-label": ariaLabel,
	id,
}: FormatSelectProps) {
	const groups = useMemo<FormatItemGroup[]>(
		() => [
			{
				value: "Default",
				items: [{ value: defaultFormatChoice, label: defaultLabel }],
			},
			...formatGroups.map((group) => ({
				value: group.label,
				items: group.formats.map((format) => ({
					value: format,
					label: formatLabels[format],
				})),
			})),
		],
		[defaultLabel]
	)
	const selected =
		groups
			.flatMap((group) => group.items)
			.find((item) => item.value === value) ?? null
	return (
		<Combobox
			items={groups}
			value={selected}
			onValueChange={(next) => next && onValueChange(next.value)}
		>
			<ComboboxInput
				id={id}
				aria-label={ariaLabel}
				placeholder="Search formats"
				className="w-full"
			/>
			<ComboboxContent>
				<ComboboxEmpty>No formats found.</ComboboxEmpty>
				<ComboboxList>
					{(group: FormatItemGroup) => (
						<ComboboxGroup key={group.value} items={group.items}>
							<ComboboxLabel>{group.value}</ComboboxLabel>
							<ComboboxCollection>
								{(item: FormatItem) => (
									<ComboboxItem key={item.value} value={item}>
										{item.label}
									</ComboboxItem>
								)}
							</ComboboxCollection>
						</ComboboxGroup>
					)}
				</ComboboxList>
			</ComboboxContent>
		</Combobox>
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
