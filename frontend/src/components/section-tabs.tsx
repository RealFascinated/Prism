import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"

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
	return (
		<Tabs value={value} onValueChange={(next) => onValueChange(next as TValue)}>
			<TabsList variant="line">
				{sections.map((item) => (
					<TabsTrigger key={item.value} value={item.value}>
						{item.label}
					</TabsTrigger>
				))}
			</TabsList>
		</Tabs>
	)
}
