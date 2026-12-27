import { useState } from "react"
import { DeleteMetricData } from "@/components/project-settings/data/delete-metric-data"
import { UnusedMetrics } from "@/components/project-settings/data/unused-metrics"
import { SettingsSection } from "@/components/shared/settings-section"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"

type DataSectionProps = {
	projectId: string
	canEdit: boolean
}

type DataMode = "unused" | "delete"

export function DataSection({ projectId, canEdit }: DataSectionProps) {
	const [mode, setMode] = useState<DataMode>("unused")

	return (
		<SettingsSection title="Data">
			<Tabs value={mode} onValueChange={(next) => setMode(next as DataMode)}>
				<TabsList>
					<TabsTrigger value="unused">Unused metrics</TabsTrigger>
					<TabsTrigger value="delete">Delete data</TabsTrigger>
				</TabsList>
			</Tabs>
			{mode === "unused" ? (
				<UnusedMetrics projectId={projectId} canEdit={canEdit} />
			) : (
				<DeleteMetricData projectId={projectId} canEdit={canEdit} />
			)}
		</SettingsSection>
	)
}
