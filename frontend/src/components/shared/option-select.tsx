import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select"

type OptionSelectProps<T extends string> = {
	value: T
	onValueChange: (value: T) => void
	options: Record<T, string>
	id?: string
	"aria-label"?: string
	className?: string
	disabled?: boolean
	size?: "sm" | "default"
}

export function OptionSelect<T extends string>({
	value,
	onValueChange,
	options,
	id,
	"aria-label": ariaLabel,
	className,
	disabled,
	size,
}: OptionSelectProps<T>) {
	return (
		<Select
			value={value}
			disabled={disabled}
			onValueChange={(next) => next && onValueChange(next)}
		>
			<SelectTrigger
				id={id}
				size={size}
				aria-label={ariaLabel}
				className={className}
			>
				<SelectValue>{(chosen: T) => options[chosen]}</SelectValue>
			</SelectTrigger>
			<SelectContent>
				{(Object.keys(options) as T[]).map((option) => (
					<SelectItem key={option} value={option}>
						{options[option]}
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	)
}
