import { useId, useState } from "react"
import { ButtonGroup, ButtonGroupText } from "@/components/ui/button-group"
import {
	Combobox,
	ComboboxContent,
	ComboboxEmpty,
	ComboboxInput,
	ComboboxItem,
	ComboboxList,
} from "@/components/ui/combobox"
import { usePropertyValueSuggestions } from "@/lib/panels/registry"
import { formatGroupValue } from "@/lib/panels/display"

type VariableComboboxProps = {
	projectId: string
	label: string
	property: string
	/** The kind `actor_id` values belong to; without it no actor ids are suggested. */
	actorKind?: string
	/** Names the values through their registered dimension; the value stored and filtered on stays the raw one. */
	dimensionKey?: string
	value: string
	onValueChange: (value: string) => void
}

/** Values come from recent events; typing narrows them by prefix on the server. */
export function VariableCombobox({
	projectId,
	label,
	property,
	actorKind,
	dimensionKey,
	value,
	onValueChange,
}: VariableComboboxProps) {
	const inputId = useId()
	const [open, setOpen] = useState(false)
	const [typed, setTyped] = useState("")
	const suggestions = usePropertyValueSuggestions(
		projectId,
		property,
		undefined,
		typed,
		open,
		actorKind
	)

	const values = suggestions.data ?? []
	const items = value && !values.includes(value) ? [value, ...values] : values

	return (
		<Combobox
			items={items}
			filter={null}
			value={value || null}
			open={open}
			onOpenChange={setOpen}
			onValueChange={(next) => onValueChange(next ?? "")}
			onInputValueChange={(next, details) => {
				if (details.reason === "input-change") {
					setTyped(next)
				}
			}}
		>
			<ButtonGroup>
				<ButtonGroupText render={<label htmlFor={inputId} />}>
					{label}
				</ButtonGroupText>
				<ComboboxInput
					id={inputId}
					placeholder="All"
					showClear={Boolean(value)}
					className="w-44"
				/>
			</ButtonGroup>
			<ComboboxContent>
				<ComboboxEmpty>
					{suggestions.isPending
						? "Loading…"
						: suggestions.isError
							? "Could not load values."
							: "No values found."}
				</ComboboxEmpty>
				<ComboboxList>
					{(item: string) => (
						<ComboboxItem key={item} value={item}>
							{formatGroupValue(item, undefined, dimensionKey)}
						</ComboboxItem>
					)}
				</ComboboxList>
			</ComboboxContent>
		</Combobox>
	)
}
