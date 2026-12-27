import { useQuery, useQueryClient } from "@tanstack/react-query"
import { InfoIcon, Loader2Icon } from "lucide-react"
import { useState } from "react"
import { toast } from "sonner"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { EmptyState } from "@/components/shared/empty-state"
import { FormMessage } from "@/components/shared/form-message"
import { useLocale } from "@/components/providers/locale-provider"
import { Button } from "@/components/ui/button"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { api } from "@/lib/http/api"
import { errorMessage } from "@/lib/http/api-error"
import { requireOk } from "@/lib/http/api-request"
import { queryKeys } from "@/lib/queries/keys"
import { unusedMetricsQuery } from "@/lib/queries/workspace/settings"
import { Timestamp } from "@/components/shared/timestamp"

type UnusedMetricsProps = {
	projectId: string
	canEdit: boolean
}

export function UnusedMetrics({ projectId, canEdit }: UnusedMetricsProps) {
	const locale = useLocale()
	const queryClient = useQueryClient()
	const unused = useQuery(unusedMetricsQuery(projectId))
	const [selected, setSelected] = useState<ReadonlySet<string>>(new Set())
	const [pending, setPending] = useState<ReadonlySet<string>>(new Set())
	const [confirmOpen, setConfirmOpen] = useState(false)

	const rows = unused.data ?? []
	const names = rows.map((row) => row.name).filter((name) => selected.has(name))
	const selectedPoints = rows
		.filter((row) => names.includes(row.name))
		.reduce((total, row) => total + row.points, 0)

	function toggle(name: string, checked: boolean) {
		setSelected((current) => {
			const next = new Set(current)
			if (checked) {
				next.add(name)
			} else {
				next.delete(name)
			}
			return next
		})
	}

	async function deleteSelected() {
		const targets = names
		setPending((current) => new Set([...current, ...targets]))
		try {
			requireOk(
				await api.DELETE("/api/v1/projects/{projectId}/metrics", {
					params: { path: { projectId } },
					body: { names: targets },
				})
			)
			setSelected((current) => {
				const next = new Set(current)
				for (const name of targets) {
					next.delete(name)
				}
				return next
			})
			await queryClient.invalidateQueries({
				queryKey: queryKeys.projectMetrics(projectId),
			})
			toast.success(
				targets.length === 1
					? "Metric deleted."
					: `${targets.length.toLocaleString(locale)} metrics deleted.`
			)
		} finally {
			setPending((current) => {
				const next = new Set(current)
				for (const name of targets) {
					next.delete(name)
				}
				return next
			})
		}
	}

	return (
		<div className="flex flex-col gap-3">
			<p className="flex items-center gap-2 text-muted-foreground">
				<InfoIcon className="size-3.5 shrink-0" aria-hidden />
				No dashboard uses these metrics, and none have reported in 90 days.
				Deleting them removes their history.
			</p>
			{unused.isPending && (
				<p role="status" className="text-muted-foreground">
					Loading unused metrics…
				</p>
			)}
			{unused.isError && <FormMessage message={errorMessage(unused.error)} />}
			{unused.isSuccess && rows.length === 0 && (
				<EmptyState title="No unused metrics" />
			)}
			{rows.length > 0 && (
				<div className="overflow-hidden rounded-xl border bg-card">
					<Table>
						<TableHeader>
							<TableRow>
								<TableHead>Metric</TableHead>
								<TableHead>Last seen</TableHead>
								<TableHead className="text-right">Points</TableHead>
								<TableHead className="text-right">Select</TableHead>
							</TableRow>
						</TableHeader>
						<TableBody>
							{rows.map((row) => {
								const name = row.name
								const isPending = pending.has(name)
								return (
									<TableRow
										key={name}
										className={isPending ? "opacity-60" : ""}
									>
										<TableCell className="font-mono">{name}</TableCell>
										<TableCell className="text-muted-foreground">
											{row.lastSeen ? <Timestamp value={row.lastSeen} /> : "–"}
										</TableCell>
										<TableCell className="text-right tabular-nums">
											{row.points.toLocaleString(locale)}
										</TableCell>
										<TableCell className="text-right">
											{isPending ? (
												<span
													role="status"
													className="inline-flex items-center gap-1.5 text-muted-foreground"
												>
													<Loader2Icon className="size-3.5 animate-spin" />
													Deleting…
												</span>
											) : (
												<input
													type="checkbox"
													className="size-4 cursor-pointer accent-primary disabled:cursor-default"
													aria-label={`Select ${name}`}
													disabled={!canEdit}
													checked={selected.has(name)}
													onChange={(event) =>
														toggle(name, event.target.checked)
													}
												/>
											)}
										</TableCell>
									</TableRow>
								)
							})}
						</TableBody>
					</Table>
					<div className="flex flex-wrap items-center justify-between gap-3 border-t px-4 py-3">
						<span aria-live="polite">
							<span className="font-medium">{names.length} selected</span>
							{names.length > 0 && (
								<span className="ml-2 text-muted-foreground">
									{selectedPoints.toLocaleString(locale)} points
								</span>
							)}
						</span>
						<Button
							variant="destructive"
							disabled={!canEdit || names.length === 0}
							onClick={() => setConfirmOpen(true)}
						>
							Delete selected
						</Button>
					</div>
				</div>
			)}
			<ConfirmDialog
				open={confirmOpen}
				onOpenChange={setConfirmOpen}
				title={
					names.length === 1
						? "Delete this metric?"
						: `Delete ${names.length} metrics?`
				}
				description={`This permanently deletes ${names.length === 1 ? "the metric" : "these metrics"} and all ${names.length === 1 ? "its" : "their"} history (${selectedPoints.toLocaleString(locale)} points). It cannot be undone.`}
				confirmLabel={names.length === 1 ? "Delete metric" : "Delete metrics"}
				confirmText={names.length === 1 ? names[0] : String(names.length)}
				destructive
				onConfirm={deleteSelected}
			/>
		</div>
	)
}
