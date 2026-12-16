import { useQueryClient, useSuspenseQuery } from "@tanstack/react-query"
import { useState } from "react"
import { toast } from "sonner"
import type { components } from "@/api/schema"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { EmptyState } from "@/components/empty-state"
import { useLocale } from "@/components/locale-provider"
import { SettingsList, SettingsSection } from "@/components/settings-section"
import { SettingsRow } from "@/components/settings-row"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { formatDateTime } from "@/lib/format"
import {
	type ActorKind,
	type ActorPreset,
	actorKindsQuery,
	actorPresetsQuery,
	saveActorKind,
} from "@/lib/queries/actors"

type ActorRules = components["schemas"]["ActorRules"]

const keyKindLabels: Record<"SECRET" | "PUBLIC", string> = {
	SECRET: "Secret",
	PUBLIC: "Public",
}

type ActorRow = {
	kind: string
	label: string
	rules: ActorRules | undefined
	preset?: ActorPreset
	enabled?: ActorKind
}

/**
 * Pairs each preset the project type offers with its enabled kind. Enabled kinds the
 * type no longer offers are kept, so an enabled kind never disappears from the list.
 */
function buildActorRows(
	presets: ActorPreset[],
	kinds: ActorKind[]
): ActorRow[] {
	const rows: ActorRow[] = presets.map((preset) => {
		const enabled = kinds.find((kind) => kind.kind === preset.kind)
		return {
			kind: preset.kind ?? "",
			label: preset.label ?? preset.kind ?? "",
			rules: enabled?.rules ?? preset.rules,
			preset,
			enabled,
		}
	})
	for (const kind of kinds) {
		if (!rows.some((row) => row.kind === kind.kind)) {
			rows.push({
				kind: kind.kind ?? "",
				label: kind.label ?? kind.kind ?? "",
				rules: kind.rules,
				enabled: kind,
			})
		}
	}
	return rows
}

type ActorsSectionProps = { projectId: string; canEdit: boolean }

/**
 * Lists the actor kinds a project can enable and lets project admins enable them.
 * The parent keys this component by project, so a selection never carries over.
 */
export function ActorsSection({ projectId, canEdit }: ActorsSectionProps) {
	const presets = useSuspenseQuery(actorPresetsQuery(projectId))
	const kinds = useSuspenseQuery(actorKindsQuery(projectId))
	const [enabling, setEnabling] = useState<ActorPreset>()
	const queryClient = useQueryClient()
	const locale = useLocale()
	const rows = buildActorRows(presets.data, kinds.data)

	return (
		<SettingsSection title="Actors">
			{rows.length === 0 && (
				<EmptyState title="No actor kinds for this project type" />
			)}
			{rows.length > 0 && (
				<SettingsList>
					{rows.map((row) => (
						<li key={row.kind}>
							<SettingsRow>
								<div className="flex min-w-0 flex-1 flex-col gap-1">
									<div className="flex flex-wrap items-center gap-2">
										<span className="font-medium">{row.label}</span>
										<Badge variant={row.enabled ? "secondary" : "outline"}>
											{row.enabled
												? row.enabled.pending
													? "Rebuilding"
													: "Enabled"
												: "Not enabled"}
										</Badge>
									</div>
									{row.rules?.keyKinds && row.rules.keyKinds.length > 0 && (
										<span className="text-xs text-muted-foreground">
											Keys:{" "}
											{row.rules.keyKinds
												.map((keyKind) => keyKindLabels[keyKind])
												.join(", ")}
										</span>
									)}
									{row.rules?.activity && row.rules.activity.length > 0 && (
										<span className="text-xs break-all text-muted-foreground">
											Activity: {row.rules.activity.join(", ")}
										</span>
									)}
									{row.rules?.partition && (
										<span className="text-xs text-muted-foreground">
											Partition: {row.rules.partition}
										</span>
									)}
									{row.rules?.acquisition &&
										row.rules.acquisition.length > 0 && (
											<span className="text-xs text-muted-foreground">
												Acquisition:{" "}
												{row.rules.acquisition
													.map((acquisition) => acquisition.key)
													.join(", ")}
											</span>
										)}
								</div>
								<div className="flex flex-col gap-0.5 text-xs text-muted-foreground sm:text-right">
									{row.enabled && row.enabled.receiptUntil && (
										<span>
											Covered until{" "}
											{formatDateTime(row.enabled.receiptUntil, locale)}
										</span>
									)}
									{row.enabled && !row.enabled.receiptUntil && (
										<span>Not built yet</span>
									)}
								</div>
								{canEdit && row.preset && !row.enabled && (
									<Button
										variant="outline"
										size="sm"
										onClick={() => setEnabling(row.preset)}
									>
										Enable
									</Button>
								)}
							</SettingsRow>
						</li>
					))}
				</SettingsList>
			)}
			<ConfirmDialog
				open={enabling !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setEnabling(undefined)
					}
				}}
				title={`Enable ${enabling?.label ?? enabling?.kind ?? ""}?`}
				description="Its actors are built from your existing events. Building can take a while on large projects."
				confirmLabel="Enable"
				onConfirm={async () => {
					if (!enabling?.kind || !enabling.preset) {
						return
					}
					await saveActorKind(queryClient, projectId, enabling.kind, {
						preset: enabling.preset,
						expectedRevision: 0,
					})
					toast.success(`${enabling.label ?? enabling.kind} enabled.`)
				}}
			/>
		</SettingsSection>
	)
}
