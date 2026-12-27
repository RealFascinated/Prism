import type { components } from "@/api/schema"
import {
	useInfiniteQuery,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query"
import { toast } from "sonner"
import { useState } from "react"
import { FormMessage } from "@/components/shared/form-message"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { EmptyState } from "@/components/shared/empty-state"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import { DropdownMenuItem } from "@/components/ui/dropdown-menu"
import { ResponsiveTable } from "@/components/shared/responsive-table"
import { errorMessage } from "@/lib/http/api-error"
import { queryKeys } from "@/lib/queries/keys"
import {
	dashboardRevisionQuery,
	dashboardRevisionsQuery,
	restoreDashboardRevision,
} from "@/lib/queries/dashboard/revisions"
import { formatDefinition, revisionAuthor } from "@/lib/dashboard/revisions"
import { Timestamp } from "@/components/shared/timestamp"

type DashboardRevisionsProps = {
	projectId: string
	dashboardId: string
	/** Restore buttons are shown only to people who can edit the dashboard. */
	canRestore: boolean
	/** Called with the restored dashboard so the editor can load it. */
	onRestored: (dashboard: components["schemas"]["DashboardResponse"]) => void
}

/** The dashboard's saved revisions, newest first, with restore and a read-only view of each definition. */
export function DashboardRevisions({
	projectId,
	dashboardId,
	canRestore,
	onRestored,
}: DashboardRevisionsProps) {
	const queryClient = useQueryClient()
	const revisions = useInfiniteQuery(
		dashboardRevisionsQuery(projectId, dashboardId)
	)
	const [restoring, setRestoring] = useState<number | null>(null)
	const [viewing, setViewing] = useState<number | null>(null)
	const rows = revisions.data?.pages.flatMap((page) => page.revisions) ?? []
	const currentNumber = rows[0]?.number

	return (
		<div className="flex flex-col gap-3">
			{revisions.isPending && (
				<p role="status" className="text-muted-foreground">
					Loading revisions…
				</p>
			)}
			{revisions.error && (
				<FormMessage message={errorMessage(revisions.error)} />
			)}
			{!revisions.error && revisions.isSuccess && rows.length === 0 && (
				<EmptyState
					title="No revisions"
					description="Nothing has been saved yet."
				/>
			)}
			{rows.length > 0 && (
				<ResponsiveTable
					rows={rows}
					rowKey={(revision) => String(revision.number)}
					columns={[
						{
							key: "name",
							header: "Name",
							primary: true,
							className: "whitespace-normal",
							cell: (revision) => (
								<div className="flex flex-col leading-tight">
									<span className="flex flex-wrap items-center gap-2">
										<span className="text-muted-foreground num">
											#{revision.number}
										</span>
										{revision.name}
										{revision.number === currentNumber && (
											<Badge variant="secondary">Current</Badge>
										)}
										{revision.source && (
											<Badge variant="outline">MCP: {revision.source}</Badge>
										)}
									</span>
									{revision.restoredFrom != null && (
										<span className="text-xs text-muted-foreground">
											Restored from #{revision.restoredFrom}
										</span>
									)}
								</div>
							),
						},
						{
							key: "saved",
							header: "Saved",
							className: "whitespace-nowrap num",
							cell: (revision) =>
								revision.createdAt ? (
									<Timestamp value={revision.createdAt} />
								) : (
									""
								),
						},
						{
							key: "author",
							header: "Author",
							cell: (revision) => {
								const author = revisionAuthor(revision)
								return author ? (
									<div className="flex min-w-0 flex-col leading-tight">
										<span className="truncate">{author.name}</span>
										{author.email && (
											<span className="truncate text-xs text-muted-foreground">
												{author.email}
											</span>
										)}
									</div>
								) : (
									<span className="text-muted-foreground">Deleted user</span>
								)
							},
						},
					]}
					actionsLabel={(revision) => `Revision #${revision.number} actions`}
					actions={(revision) => (
						<>
							<DropdownMenuItem onClick={() => setViewing(revision.number)}>
								View definition
							</DropdownMenuItem>
							{canRestore && revision.number !== currentNumber && (
								<DropdownMenuItem onClick={() => setRestoring(revision.number)}>
									Restore
								</DropdownMenuItem>
							)}
						</>
					)}
				/>
			)}
			{revisions.hasNextPage && (
				<Button
					variant="outline"
					className="self-center"
					disabled={revisions.isFetchingNextPage}
					onClick={() => void revisions.fetchNextPage()}
				>
					{revisions.isFetchingNextPage ? "Loading…" : "Load more"}
				</Button>
			)}
			<ConfirmDialog
				open={restoring !== null}
				onOpenChange={(open) => !open && setRestoring(null)}
				title={`Restore revision #${restoring ?? ""}?`}
				description="This creates a new revision with its contents and discards unsaved changes."
				confirmLabel="Restore"
				onConfirm={async () => {
					if (restoring === null) {
						return
					}
					const dashboard = await restoreDashboardRevision(
						projectId,
						dashboardId,
						restoring
					)
					queryClient.setQueryData(
						queryKeys.dashboard(projectId, dashboardId),
						dashboard
					)
					await queryClient.invalidateQueries({
						queryKey: queryKeys.dashboards(projectId),
					})
					onRestored(dashboard)
					toast.success(`Restored revision #${restoring}.`)
				}}
			/>
			<DefinitionDialog
				projectId={projectId}
				dashboardId={dashboardId}
				revisionNumber={viewing}
				onClose={() => setViewing(null)}
			/>
		</div>
	)
}

type DefinitionDialogProps = {
	projectId: string
	dashboardId: string
	revisionNumber: number | null
	onClose: () => void
}

function DefinitionDialog({
	projectId,
	dashboardId,
	revisionNumber,
	onClose,
}: DefinitionDialogProps) {
	const revision = useQuery({
		...dashboardRevisionQuery(projectId, dashboardId, revisionNumber ?? 0),
		enabled: revisionNumber !== null,
	})
	return (
		<Dialog
			open={revisionNumber !== null}
			onOpenChange={(open) => !open && onClose()}
		>
			<DialogContent className="sm:max-w-3xl">
				<DialogHeader>
					<DialogTitle>Revision #{revisionNumber}</DialogTitle>
					<DialogDescription>
						The saved definition, read-only.
					</DialogDescription>
				</DialogHeader>
				{revision.error && (
					<FormMessage message={errorMessage(revision.error)} />
				)}
				{revision.isPending && (
					<p className="text-sm text-muted-foreground">Loading…</p>
				)}
				{revision.data && (
					<pre className="max-h-[60vh] overflow-auto rounded-md border bg-muted/40 p-3 text-xs">
						{formatDefinition(revision.data.definition)}
					</pre>
				)}
			</DialogContent>
		</Dialog>
	)
}
