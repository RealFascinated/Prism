import {
	useInfiniteQuery,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query"
import { toast } from "sonner"
import { useState } from "react"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { EmptyState } from "@/components/empty-state"
import { useLocale } from "@/components/locale-provider"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { errorMessage } from "@/lib/api-error"
import { formatDateTime } from "@/lib/format"
import { queryKeys } from "@/lib/queries/keys"
import {
	dashboardRevisionQuery,
	dashboardRevisionsQuery,
	restoreDashboardRevision,
} from "@/lib/queries/revisions"
import { formatDefinition, revisionAuthor } from "@/lib/revisions"

type DashboardRevisionsProps = {
	projectId: string
	dashboardId: string
	/** Restore buttons are shown only to people who can edit the dashboard. */
	canRestore: boolean
	/** Called with the restored dashboard so the editor can load it. */
	onRestored: (dashboard: {
		name?: string
		definition?: unknown
		version?: number
	}) => void
}

/** The dashboard's saved revisions, newest first, with restore and a read-only view of each definition. */
export function DashboardRevisions({
	projectId,
	dashboardId,
	canRestore,
	onRestored,
}: DashboardRevisionsProps) {
	const locale = useLocale()
	const queryClient = useQueryClient()
	const revisions = useInfiniteQuery(
		dashboardRevisionsQuery(projectId, dashboardId)
	)
	const [restoring, setRestoring] = useState<number | null>(null)
	const [viewing, setViewing] = useState<number | null>(null)
	const rows =
		revisions.data?.pages.flatMap((page) => page.revisions ?? []) ?? []
	const currentNumber = rows[0]?.number

	return (
		<div className="flex flex-col gap-3">
			{revisions.error && (
				<p role="alert" className="text-sm text-destructive">
					{errorMessage(revisions.error)}
				</p>
			)}
			{!revisions.error && revisions.isSuccess && rows.length === 0 && (
				<EmptyState
					title="No revisions"
					description="Nothing has been saved yet."
				/>
			)}
			{rows.length > 0 && (
				<div className="overflow-hidden rounded-lg border bg-card">
					<Table>
						<TableHeader>
							<TableRow>
								<TableHead>#</TableHead>
								<TableHead>Saved</TableHead>
								<TableHead>Author</TableHead>
								<TableHead>Name</TableHead>
								<TableHead />
							</TableRow>
						</TableHeader>
						<TableBody>
							{rows.map((revision) => {
								const author = revisionAuthor(revision)
								const isCurrent = revision.number === currentNumber
								return (
									<TableRow key={revision.number}>
										<TableCell className="num">{revision.number}</TableCell>
										<TableCell className="whitespace-nowrap num">
											{revision.createdAt
												? formatDateTime(revision.createdAt, locale)
												: ""}
										</TableCell>
										<TableCell>
											{author ? (
												<div className="flex min-w-0 flex-col leading-tight">
													<span className="truncate">{author.name}</span>
													{author.email && (
														<span className="truncate text-xs text-muted-foreground">
															{author.email}
														</span>
													)}
												</div>
											) : (
												<span className="text-muted-foreground">
													Deleted user
												</span>
											)}
										</TableCell>
										<TableCell className="whitespace-normal">
											<div className="flex flex-col leading-tight">
												<span className="flex items-center gap-2">
													{revision.name}
													{isCurrent && (
														<Badge variant="secondary">Current</Badge>
													)}
													{revision.source && (
														<Badge variant="outline">
															MCP: {revision.source}
														</Badge>
													)}
												</span>
												{revision.restoredFrom != null && (
													<span className="text-xs text-muted-foreground">
														Restored from #{revision.restoredFrom}
													</span>
												)}
											</div>
										</TableCell>
										<TableCell>
											<div className="flex justify-end gap-1">
												<Button
													variant="ghost"
													size="sm"
													onClick={() => setViewing(revision.number ?? null)}
												>
													View definition
												</Button>
												{canRestore && !isCurrent && (
													<Button
														variant="outline"
														size="sm"
														onClick={() =>
															setRestoring(revision.number ?? null)
														}
													>
														Restore
													</Button>
												)}
											</div>
										</TableCell>
									</TableRow>
								)
							})}
						</TableBody>
					</Table>
				</div>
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
					<p role="alert" className="text-sm text-destructive">
						{errorMessage(revision.error)}
					</p>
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
