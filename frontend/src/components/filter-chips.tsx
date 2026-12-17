import { Button } from "@/components/ui/button"

export type FilterChipOption = {
	value: string
	label: string
	count: number
}

type FilterChipsProps = {
	/** Names the group for screen readers, such as "Servers". */
	label: string
	options: readonly FilterChipOption[]
	selected: readonly string[]
	onChange: (selected: string[]) => void
}

/**
 * Multi-select chips above a table: each shows its value and row count. Chosen values narrow the
 * table; nothing chosen shows every row.
 */
export function FilterChips({
	label,
	options,
	selected,
	onChange,
}: FilterChipsProps) {
	const toggle = (value: string) =>
		onChange(
			selected.includes(value)
				? selected.filter((chosen) => chosen !== value)
				: [...selected, value]
		)
	return (
		<div role="group" aria-label={label} className="flex flex-wrap gap-1.5">
			{options.map((option) => {
				const chosen = selected.includes(option.value)
				return (
					<Button
						key={option.value}
						variant={chosen ? "secondary" : "outline"}
						size="sm"
						aria-pressed={chosen}
						onClick={() => toggle(option.value)}
					>
						{option.label}
						<span className="text-muted-foreground tabular-nums">
							{option.count}
						</span>
					</Button>
				)
			})}
		</div>
	)
}
