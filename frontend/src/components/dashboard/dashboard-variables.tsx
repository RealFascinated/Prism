import { VariableCombobox } from "@/components/dashboard/variable-combobox"
import type { DashboardVariable } from "@/lib/dashboard/dashboards"

export function VariableControls({
	projectId,
	variables,
	values,
	onValueChange,
}: {
	projectId: string
	variables: readonly DashboardVariable[]
	values: Record<string, string>
	onValueChange: (name: string, value: string) => void
}) {
	return variables.map((variable) => (
		<VariableCombobox
			key={variable.name}
			projectId={projectId}
			label={variable.label ?? variable.name}
			property={variable.property}
			actorKind={variable.actor_kind}
			dimensionKey={variable.property}
			value={values[variable.name]}
			onValueChange={(next) => onValueChange(variable.name, next)}
		/>
	))
}
