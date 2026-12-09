import {
	ChevronDownIcon,
	ChevronLeftIcon,
	ChevronRightIcon,
} from "lucide-react"
import { cn } from "cn"
import { DayPicker, getDefaultClassNames } from "react-day-picker"
import { buttonVariants } from "@/components/ui/button"

function Calendar({
	className,
	classNames,
	showOutsideDays = true,
	...props
}: React.ComponentProps<typeof DayPicker>) {
	const defaultClassNames = getDefaultClassNames()

	return (
		<DayPicker
			showOutsideDays={showOutsideDays}
			className={cn("bg-transparent p-3 [--cell-size:--spacing(8)]", className)}
			classNames={{
				root: cn("w-fit", defaultClassNames.root),
				months: cn("relative flex flex-col gap-4", defaultClassNames.months),
				month: cn("flex w-full flex-col gap-3", defaultClassNames.month),
				nav: cn(
					"absolute inset-x-0 top-0 flex w-full items-center justify-between",
					defaultClassNames.nav
				),
				button_previous: cn(
					buttonVariants({ variant: "ghost" }),
					"size-(--cell-size) p-0 select-none aria-disabled:opacity-50",
					defaultClassNames.button_previous
				),
				button_next: cn(
					buttonVariants({ variant: "ghost" }),
					"size-(--cell-size) p-0 select-none aria-disabled:opacity-50",
					defaultClassNames.button_next
				),
				month_caption: cn(
					"flex h-(--cell-size) w-full items-center justify-center px-(--cell-size)",
					defaultClassNames.month_caption
				),
				caption_label: cn(
					"text-sm font-medium select-none",
					defaultClassNames.caption_label
				),
				month_grid: cn("w-full border-collapse", defaultClassNames.month_grid),
				weekdays: cn("flex", defaultClassNames.weekdays),
				weekday: cn(
					"flex-1 text-[0.8rem] font-normal text-muted-foreground select-none",
					defaultClassNames.weekday
				),
				week: cn("mt-1 flex w-full", defaultClassNames.week),
				day: cn(
					"relative aspect-square h-full w-full p-0 text-center select-none",
					defaultClassNames.day
				),
				day_button: cn(
					"size-(--cell-size) w-full rounded-md text-[13px] num hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/30 disabled:pointer-events-none",
					defaultClassNames.day_button
				),
				selected: cn(
					"[&>button]:bg-primary [&>button]:text-primary-foreground [&>button]:hover:bg-primary",
					defaultClassNames.selected
				),
				today: cn("[&>button]:bg-muted", defaultClassNames.today),
				outside: cn("text-muted-foreground", defaultClassNames.outside),
				disabled: cn(
					"text-muted-foreground opacity-40",
					defaultClassNames.disabled
				),
				hidden: cn("invisible", defaultClassNames.hidden),
				...classNames,
			}}
			components={{
				Chevron: ({ className: chevronClassName, orientation }) => {
					const Icon =
						orientation === "left"
							? ChevronLeftIcon
							: orientation === "right"
								? ChevronRightIcon
								: ChevronDownIcon
					return <Icon className={cn("size-4", chevronClassName)} />
				},
			}}
			{...props}
		/>
	)
}

export { Calendar }
