import type { Control, FieldErrors } from "react-hook-form"
import type { ActorKind } from "@/lib/queries/actors"
import {
	type ActorFamily,
	maxHorizonDays,
	minHorizonDays,
} from "@/lib/panels/actor-measures"
import type { AcquisitionGroup, PanelFormValues } from "@/lib/panels/panel-form"
import {
	InputField,
	SelectField,
} from "@/components/panel-editor/controlled-fields"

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
				<SelectField
					control={control}
					name="stream"
					id="panel-stream"
					label="Stream"
					options={streamOptions}
					emptyKey={allStreamsKey}
					invalid={!!errors.stream}
					description="Actors count as active on the events of this stream."
				/>
			)}
			{family === "cohort" && (
				<InputField
					control={control}
					name="horizonDays"
					id="panel-horizon"
					label="Horizon (days)"
					error={errors.horizonDays}
					inputMode="numeric"
					placeholder={`${minHorizonDays} to ${maxHorizonDays}`}
				/>
			)}
			{family === "cohort" && dimensions.length > 0 && (
				<SelectField
					control={control}
					name="acquisitionDimension"
					id="panel-acquisition"
					label="Acquisition"
					options={dimensionOptions}
					emptyKey={noAcquisitionKey}
					invalid={!!errors.acquisitionDimension}
					error={errors.acquisitionDimension}
				/>
			)}
			{family === "cohort" && acquisitionDimension !== "" && (
				<SelectField
					control={control}
					name="acquisitionGroup"
					id="panel-acquisition-group"
					label="Acquisition group"
					options={acquisitionGroupLabels}
					invalid={!!errors.acquisitionGroup}
				/>
			)}
			{family === "cohort" &&
				acquisitionDimension !== "" &&
				acquisitionGroup === "value" && (
					<InputField
						control={control}
						name="acquisitionValue"
						id="panel-acquisition-value"
						label="Value"
						error={errors.acquisitionValue}
					/>
				)}
		</>
	)
}
