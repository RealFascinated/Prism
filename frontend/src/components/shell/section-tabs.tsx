import { useRef } from "react"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { useScrollEdges } from "@/hooks/use-scroll-edges"

type TabSection<TValue extends string> = {
	value: TValue
	label: string
}

type SectionTabsProps<TValue extends string> = {
	sections: readonly TabSection<TValue>[]
	value: TValue
	onValueChange: (next: TValue) => void
}

export function SectionTabs<TValue extends string>({
	sections,
	value,
	onValueChange,
}: SectionTabsProps<TValue>) {
	const listRef = useRef<HTMLDivElement>(null)
	const overflow = useScrollEdges(listRef)

	return (
		<Tabs
			className="relative min-w-0"
			value={value}
			onValueChange={(next) => onValueChange(next as TValue)}
		>
			<TabsList ref={listRef} variant="line">
				{sections.map((item) => (
					<TabsTrigger key={item.value} value={item.value}>
						{item.label}
					</TabsTrigger>
				))}
			</TabsList>
			{overflow.start && (
				<span
					aria-hidden
					className="pointer-events-none absolute inset-y-0 left-0 w-5 bg-gradient-to-r from-background md:hidden"
				/>
			)}
			{overflow.end && (
				<span
					aria-hidden
					className="pointer-events-none absolute inset-y-0 right-0 w-5 bg-gradient-to-l from-background md:hidden"
				/>
			)}
		</Tabs>
	)
}
