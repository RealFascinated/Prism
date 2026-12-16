import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { OptionSelect } from "@/components/option-select"
import { SuggestionInput } from "@/components/ui/suggestion-input"
import {
	useEventNameSuggestions,
	useMetricLabelKeys,
	useMetricLabelValueSuggestions,
	useMetricSuggestions,
	usePropertyKeys,
	usePropertyValueSuggestions,
} from "@/lib/registry"
import { actorKindsQuery } from "@/lib/queries/actors"
import { variableToken } from "@/lib/dashboard-variables"
import { actorIdField, builtInFields } from "@/lib/property-keys"

type BaseProps = {
	projectId: string
	value: string
	onValueChange: (value: string) => void
	id?: string
	invalid?: boolean
	placeholder?: string
	"aria-label"?: string
}

export function EventNameInput({ projectId, ...props }: BaseProps) {
	const [open, setOpen] = useState(false)
	const suggestions = useEventNameSuggestions(projectId, props.value, open)
	return (
		<SuggestionInput
			{...props}
			items={suggestions.data ?? []}
			serverFiltered
			loading={suggestions.isPending}
			onOpenChange={setOpen}
			emptyText="No events found."
		/>
	)
}

export function MetricNameInput({ projectId, ...props }: BaseProps) {
	const [open, setOpen] = useState(false)
	const suggestions = useMetricSuggestions(projectId, props.value, open)
	const kinds = new Map(
		(suggestions.data ?? []).map((metric) => [metric.name, metric.kind])
	)
	return (
		<SuggestionInput
			{...props}
			items={(suggestions.data ?? []).flatMap((metric) =>
				metric.name ? [metric.name] : []
			)}
			itemDetail={(name) => kinds.get(name)}
			serverFiltered
			loading={suggestions.isPending}
			onOpenChange={setOpen}
			emptyText="No metrics found."
		/>
	)
}

type PropertyInputProps = BaseProps & {
	eventName?: string
	/** Suggests the label keys of this metric instead of event properties; an empty name suggests nothing. */
	metric?: string
	/** Adds `actor_id` and `event_name`, which group-by and filters accept next to properties. */
	withBuiltIns?: boolean
}

export function PropertyInput({
	projectId,
	eventName,
	metric,
	withBuiltIns,
	...props
}: PropertyInputProps) {
	const [open, setOpen] = useState(false)
	const isMetric = metric !== undefined
	const properties = usePropertyKeys(projectId, eventName, open && !isMetric)
	const labels = useMetricLabelKeys(projectId, metric ?? "", open && isMetric)
	const keys = isMetric ? labels : properties
	const items = [
		...(withBuiltIns && !isMetric ? builtInFields : []),
		...(keys.data ?? []),
	]
	return (
		<SuggestionInput
			{...props}
			items={items}
			loading={keys.isPending && (!isMetric || metric !== "")}
			onOpenChange={setOpen}
			emptyText={
				isMetric
					? metric === ""
						? "Choose a metric first."
						: "No labels found."
					: "No properties found."
			}
		/>
	)
}

type ValueInputProps = BaseProps & {
	property: string
	eventName?: string
	/** Suggests the values of this metric's label instead of event property values. */
	metric?: string
	/** The kind the `actor_id` values belong to; without it no actor ids are suggested. */
	actorKind?: string
	variableNames: string[]
}

/** Suggests values seen for the property and the dashboard's variables as `${name}`. */
export function ValueInput({
	projectId,
	property,
	eventName,
	metric,
	actorKind,
	variableNames,
	...props
}: ValueInputProps) {
	const [open, setOpen] = useState(false)
	const isMetric = metric !== undefined
	const eventValues = usePropertyValueSuggestions(
		projectId,
		property,
		eventName,
		props.value,
		open && !isMetric,
		actorKind
	)
	const labelValues = useMetricLabelValueSuggestions(
		projectId,
		metric ?? "",
		property,
		props.value,
		open && isMetric
	)
	const values = isMetric ? labelValues : eventValues
	const items = [...variableNames.map(variableToken), ...(values.data ?? [])]
	return (
		<SuggestionInput
			{...props}
			items={items}
			serverFiltered
			loading={values.isPending && property !== "" && metric !== ""}
			onOpenChange={setOpen}
			emptyText={
				property === ""
					? "Choose a property first."
					: property === actorIdField && !actorKind
						? "Choose an actor kind first."
						: "No values found."
			}
		/>
	)
}

type ActorKindSelectProps = {
	projectId: string
	value: string
	onValueChange: (value: string) => void
	id?: string
	"aria-label"?: string
}

/** Picks one of the project's enabled actor kinds, which says whose ids an `actor_id` names. */
export function ActorKindSelect({ projectId, ...props }: ActorKindSelectProps) {
	const kinds = useQuery(actorKindsQuery(projectId))
	const options = Object.fromEntries(
		(kinds.data ?? []).flatMap((kind): [string, string][] =>
			kind.kind ? [[kind.kind, kind.label ?? kind.kind]] : []
		)
	)
	return <OptionSelect {...props} options={options} className="w-full" />
}
