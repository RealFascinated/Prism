import { Controller, type Control, type FieldErrors } from "react-hook-form"
import { OptionSelect } from "@/components/shared/option-select"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import type { ActorKind } from "@/lib/queries/actors"
import {
	type ActorFamily,
	maxHorizonDays,
	minHorizonDays,
} from "@/lib/panels/actor-measures"
import type { AcquisitionGroup, PanelFormValues } from "@/lib/panels/panel-form"

/** Menu key for "no stream": the stream field itself holds an empty string, which a select cannot key on. */
const allStreamsKey = "__all__"
/** Menu key for "no acquisition dimension", for the same reason. */
const noAcquisitionKey = "__none__"

const acquisitionGroupLabels: Record<AcquisitionGroup, string> = {
	all: "Every actor",
	none: "Actors without a value",
	value: "One value",
}

type ActorFieldsProps = {
	control: Control<PanelFormValues>
	errors: FieldErrors<PanelFormValues>
	/** The kind the panel reads, whose declared streams and acquisition dimensions the menus list. */
	kind: ActorKind | undefined
	family: ActorFamily | undefined
	acquisitionGroup: AcquisitionGroup
	acquisitionDimension: string
}

/**
 * The stream, horizon and acquisition fields of an actors panel. Streams and dimensions come from the kind; the
 * horizon and acquisition fields appear only for cohort measures, as the query endpoint rejects them otherwise.
 */
export function ActorFields({
	control,
	errors,
	kind,
	family,
	acquisitionGroup,
	acquisitionDimension,
}: ActorFieldsProps) {
	const streams = kind?.rules.streams ?? []
	const dimensions = kind?.rules.acquisition ?? []
	const streamOptions: Record<string, string> = {
		[allStreamsKey]: "All streams",
		...Object.fromEntries(
			streams.flatMap((stream) => (stream.id ? [[stream.id, stream.id]] : []))
		),
	}
	const dimensionOptions: Record<string, string> = {
		[noAcquisitionKey]: "No grouping",
		...Object.fromEntries(
			dimensions.flatMap((dimension) =>
				dimension.key ? [[dimension.key, dimension.key]] : []
			)
		),
	}
	return (
		<>
			{streams.length > 0 && (
				<Field data-invalid={!!errors.stream}>
					<FieldLabel htmlFor="panel-stream">Stream</FieldLabel>
					<Controller
						control={control}
						name="stream"
						render={({ field }) => (
							<OptionSelect
								id="panel-stream"
								value={field.value === "" ? allStreamsKey : field.value}
								onValueChange={(next) =>
									field.onChange(next === allStreamsKey ? "" : next)
								}
								options={streamOptions}
								className="w-full"
							/>
						)}
					/>
					<FieldDescription>
						Actors count as active on the events of this stream.
					</FieldDescription>
				</Field>
			)}
			{family === "cohort" && (
				<Field data-invalid={!!errors.horizonDays}>
					<FieldLabel htmlFor="panel-horizon">Horizon (days)</FieldLabel>
					<Controller
						control={control}
						name="horizonDays"
						render={({ field }) => (
							<Input
								id="panel-horizon"
								inputMode="numeric"
								autoComplete="off"
								placeholder={`${minHorizonDays} to ${maxHorizonDays}`}
								aria-invalid={!!errors.horizonDays}
								value={field.value}
								onChange={(event) => field.onChange(event.target.value)}
							/>
						)}
					/>
					<FieldError errors={[errors.horizonDays]} />
				</Field>
			)}
			{family === "cohort" && dimensions.length > 0 && (
				<Field data-invalid={!!errors.acquisitionDimension}>
					<FieldLabel htmlFor="panel-acquisition">Acquisition</FieldLabel>
					<Controller
						control={control}
						name="acquisitionDimension"
						render={({ field }) => (
							<OptionSelect
								id="panel-acquisition"
								value={field.value === "" ? noAcquisitionKey : field.value}
								onValueChange={(next) =>
									field.onChange(next === noAcquisitionKey ? "" : next)
								}
								options={dimensionOptions}
								className="w-full"
							/>
						)}
					/>
					<FieldError errors={[errors.acquisitionDimension]} />
				</Field>
			)}
			{family === "cohort" && acquisitionDimension !== "" && (
				<Field data-invalid={!!errors.acquisitionGroup}>
					<FieldLabel htmlFor="panel-acquisition-group">
						Acquisition group
					</FieldLabel>
					<Controller
						control={control}
						name="acquisitionGroup"
						render={({ field }) => (
							<OptionSelect
								id="panel-acquisition-group"
								value={field.value}
								onValueChange={field.onChange}
								options={acquisitionGroupLabels}
								className="w-full"
							/>
						)}
					/>
				</Field>
			)}
			{family === "cohort" &&
				acquisitionDimension !== "" &&
				acquisitionGroup === "value" && (
					<Field data-invalid={!!errors.acquisitionValue}>
						<FieldLabel htmlFor="panel-acquisition-value">Value</FieldLabel>
						<Controller
							control={control}
							name="acquisitionValue"
							render={({ field }) => (
								<Input
									id="panel-acquisition-value"
									autoComplete="off"
									aria-invalid={!!errors.acquisitionValue}
									value={field.value}
									onChange={(event) => field.onChange(event.target.value)}
								/>
							)}
						/>
						<FieldError errors={[errors.acquisitionValue]} />
					</Field>
				)}
		</>
	)
}
