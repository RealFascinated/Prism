import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group"
import { type PanelSource, panelSourceLabels } from "@/lib/panels/panel-form"

type SourcePickerProps = {
	value: PanelSource
	/** The sources to offer; the actors source is left out until the project has an enabled kind. */
	sources: readonly PanelSource[]
	onValueChange: (source: PanelSource) => void
}

/** Picks where a panel's numbers come from; every choice is a toggle with the same width. */
export function SourcePicker({
	value,
	sources,
	onValueChange,
}: SourcePickerProps) {
	return (
		<ToggleGroup
			variant="outline"
			aria-label="Data source"
			className="grid w-full grid-cols-3"
			value={[value]}
			onValueChange={(next) => {
				const chosen = sources.find((source) => source === next[0])
				if (chosen) {
					onValueChange(chosen)
				}
			}}
		>
			{sources.map((source) => (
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
