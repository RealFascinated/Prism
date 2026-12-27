import type { UseInfiniteQueryResult } from "@tanstack/react-query"
import { Fragment } from "react"
import { FormMessage } from "@/components/shared/form-message"
import { EmptyState } from "@/components/shared/empty-state"
import { ResponsiveTable } from "@/components/shared/responsive-table"
import { Button } from "@/components/ui/button"
import { errorMessage } from "@/lib/http/api-error"
import {
	type AuditEvent,
	auditDetailEntries,
	describeAuditEvent,
} from "@/lib/project/audit"
import type { ResponsiveColumn } from "@/lib/responsive-table"
import { useLocale } from "@/components/providers/locale-provider"
import { formatDateTime } from "@/lib/format/format"

type AuditLogTableProps = {
	events: Pick<
		UseInfiniteQueryResult<{ pages: { events?: AuditEvent[] }[] }>,
		| "data"
		| "error"
		| "isSuccess"
		| "isPending"
		| "hasNextPage"
		| "isFetchingNextPage"
		| "fetchNextPage"
	>
}

function columns(locale: string): ResponsiveColumn<AuditEvent>[] {
	return [
		{
			key: "when",
			header: "When",
			className: "whitespace-nowrap num",
			cell: (event) =>
				event.createdAt ? (
					<time dateTime={event.createdAt}>
						{formatDateTime(event.createdAt, locale)}
					</time>
				) : (
					"–"
				),
		},
		{
			key: "actor",
			header: "Actor",
			cell: (event) =>
				event.actorName || event.actorEmail ? (
					<div className="flex min-w-0 flex-col leading-tight">
						<span className="truncate">
							{event.actorName || event.actorEmail}
						</span>
						{event.actorName && event.actorEmail && (
							<span className="truncate text-xs text-muted-foreground">
								{event.actorEmail}
							</span>
						)}
					</div>
				) : (
					<span className="text-muted-foreground">Unknown</span>
				),
		},
		{
			key: "action",
			header: "Action",
			primary: true,
			className: "whitespace-normal",
			cell: (event) => describeAuditEvent(event),
		},
		{
			key: "ip",
			header: "IP",
			className: "text-muted-foreground num",
			cell: (event) => event.ip,
		},
	]
}

/** The pages of audit events loaded so far, with the empty, error and load-more states. */
export function AuditLogTable({ events }: AuditLogTableProps) {
	const locale = useLocale()
	const rows = events.data?.pages.flatMap((page) => page.events ?? []) ?? []

	return (
		<>
			{events.isPending && (
				<p role="status" className="text-muted-foreground">
					Loading audit log…
				</p>
			)}
			{events.error && <FormMessage message={errorMessage(events.error)} />}
			{!events.error && events.isSuccess && rows.length === 0 && (
				<EmptyState
					title="No events"
					description="Nothing matches these filters."
				/>
			)}
			{rows.length > 0 && (
				<ResponsiveTable
					rows={rows}
					rowKey={(event) => event.id}
					columns={columns(locale)}
					detail={(event) => <AuditDetail event={event} />}
				/>
			)}
			{events.hasNextPage && (
				<Button
					variant="outline"
					className="self-center"
					disabled={events.isFetchingNextPage}
					onClick={() => void events.fetchNextPage()}
				>
					{events.isFetchingNextPage ? "Loading…" : "Load more"}
				</Button>
			)}
		</>
	)
}

function AuditDetail({ event }: { event: AuditEvent }) {
	const entries = auditDetailEntries(event.detail)

	return (
		<>
			<dl className="grid grid-cols-[max-content_1fr] gap-x-4 gap-y-1 text-xs">
				{entries.map((entry) => (
					<Fragment key={entry.key}>
						<dt className="text-muted-foreground">{entry.label}</dt>
						<dd className="break-all">{entry.value}</dd>
					</Fragment>
				))}
				{event.userAgent && (
					<>
						<dt className="text-muted-foreground">User agent</dt>
						<dd className="break-all">{event.userAgent}</dd>
					</>
				)}
			</dl>
			{entries.length === 0 && !event.userAgent && (
				<p className="text-xs text-muted-foreground">No more details.</p>
			)}
		</>
	)
}
