import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group"
import {
	type PanelSource,
	panelSourceLabels,
	panelSources,
} from "@/lib/panel-form"

type SourcePickerProps = {
	value: PanelSource
	onValueChange: (source: PanelSource) => void
}

/** Switches a panel between reading events and reading metrics. */
export function SourcePicker({ value, onValueChange }: SourcePickerProps) {
	return (
		<ToggleGroup
			variant="outline"
			aria-label="Data source"
			className="grid w-full grid-cols-2"
			value={[value]}
			onValueChange={(next) => {
				const chosen = panelSources.find((source) => source === next[0])
				if (chosen) {
					onValueChange(chosen)
				}
			}}
		>
			{panelSources.map((source) => (
				<ToggleGroupItem
					key={source}
					value={source}
					className="aria-pressed:border-primary aria-pressed:bg-muted aria-pressed:ring-1 aria-pressed:ring-primary"
				>
					{panelSourceLabels[source]}
				</ToggleGroupItem>
			))}
		</ToggleGroup>
	)
}
