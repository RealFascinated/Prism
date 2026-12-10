import {
	Combobox,
	ComboboxContent,
	ComboboxEmpty,
	ComboboxInput,
	ComboboxItem,
	ComboboxList,
} from "@/components/ui/combobox"

type SuggestionInputProps = {
	value: string
	onValueChange: (value: string) => void
	items: string[]
	/** Muted text shown beside an item, such as its kind. */
	itemDetail?: (item: string) => string | undefined
	/** Server-side suggestions are already narrowed to the typed text, so they are not filtered again. */
	serverFiltered?: boolean
	onOpenChange?: (open: boolean) => void
	loading?: boolean
	placeholder?: string
	emptyText?: string
	id?: string
	invalid?: boolean
	className?: string
	"aria-label"?: string
}

/**
 * A text input that suggests values but accepts anything typed, since a name
 * the project has not sent yet is still a valid choice.
 */
export function SuggestionInput({
	value,
	onValueChange,
	items,
	itemDetail,
	serverFiltered,
	onOpenChange,
	loading,
	placeholder,
	emptyText = "No suggestions.",
	id,
	invalid,
	className,
	"aria-label": ariaLabel,
}: SuggestionInputProps) {
	return (
		<Combobox
			items={items}
			filter={serverFiltered ? null : undefined}
			inputValue={value}
			onInputValueChange={(next, details) => {
				if (
					details.reason === "input-change" ||
					details.reason === "item-press"
				) {
					onValueChange(next)
				}
			}}
			onOpenChange={onOpenChange}
		>
			<ComboboxInput
				id={id}
				aria-label={ariaLabel}
				aria-invalid={invalid}
				autoComplete="off"
				placeholder={placeholder}
				className={className}
			/>
			<ComboboxContent>
				<ComboboxEmpty>{loading ? "Loading…" : emptyText}</ComboboxEmpty>
				<ComboboxList>
					{(item: string) => (
						<ComboboxItem key={item} value={item}>
							<span className="flex-1">{item}</span>
							{itemDetail && (
								<span className="text-xs text-muted-foreground">
									{itemDetail(item)}
								</span>
							)}
						</ComboboxItem>
					)}
				</ComboboxList>
			</ComboboxContent>
		</Combobox>
	)
}
