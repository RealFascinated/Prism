import { useState } from "react"
import { SuggestionInput } from "@/components/ui/suggestion-input"
import {
	useEventNameSuggestions,
	usePropertyKeys,
	usePropertyValueSuggestions,
} from "@/lib/registry"
import { builtInFields, variableToken } from "@/lib/panel-form"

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

type PropertyInputProps = BaseProps & {
	eventName?: string
	/** Adds `actor_id` and `event_name`, which group-by and filters accept next to properties. */
	withBuiltIns?: boolean
}

export function PropertyInput({
	projectId,
	eventName,
	withBuiltIns,
	...props
}: PropertyInputProps) {
	const [open, setOpen] = useState(false)
	const keys = usePropertyKeys(projectId, eventName, open)
	const items = [...(withBuiltIns ? builtInFields : []), ...(keys.data ?? [])]
	return (
		<SuggestionInput
			{...props}
			items={items}
			loading={keys.isPending}
			onOpenChange={setOpen}
			emptyText="No properties found."
		/>
	)
}

type ValueInputProps = BaseProps & {
	property: string
	eventName?: string
	variableNames: string[]
}

/** Suggests values seen for the property and the dashboard's variables as `${name}`. */
export function ValueInput({
	projectId,
	property,
	eventName,
	variableNames,
	...props
}: ValueInputProps) {
	const [open, setOpen] = useState(false)
	const values = usePropertyValueSuggestions(
		projectId,
		property,
		eventName,
		props.value,
		open
	)
	const items = [...variableNames.map(variableToken), ...(values.data ?? [])]
	return (
		<SuggestionInput
			{...props}
			items={items}
			serverFiltered
			loading={values.isPending && property !== ""}
			onOpenChange={setOpen}
			emptyText={
				property === "" ? "Choose a property first." : "No values found."
			}
		/>
	)
}
