import type { UseInfiniteQueryResult } from "@tanstack/react-query"
import { ChevronDownIcon, ChevronRightIcon } from "lucide-react"
import { Fragment, useState } from "react"
import { EmptyState } from "@/components/empty-state"
import { useLocale } from "@/components/locale-provider"
import { Button } from "@/components/ui/button"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { errorMessage } from "@/lib/api-error"
import {
	type AuditEvent,
	auditDetailEntries,
	describeAuditEvent,
} from "@/lib/audit"
import { formatDateTime } from "@/lib/format"

type AuditLogTableProps = {
	events: Pick<
		UseInfiniteQueryResult<{ pages: { events?: AuditEvent[] }[] }>,
		| "data"
		| "error"
		| "isSuccess"
		| "hasNextPage"
		| "isFetchingNextPage"
		| "fetchNextPage"
	>
}

/** The pages of audit events loaded so far, with the empty, error and load-more states. */
export function AuditLogTable({ events }: AuditLogTableProps) {
	const locale = useLocale()
	const rows = events.data?.pages.flatMap((page) => page.events ?? []) ?? []

	return (
		<>
			{events.error && (
				<p role="alert" className="text-sm text-destructive">
					{errorMessage(events.error)}
				</p>
			)}
			{!events.error && events.isSuccess && rows.length === 0 && (
				<EmptyState
					title="No events"
					description="Nothing matches these filters."
				/>
			)}
			{rows.length > 0 && (
				<div className="overflow-hidden rounded-lg border bg-card">
					<Table>
						<TableHeader>
							<TableRow>
								<TableHead className="w-8" />
								<TableHead>When</TableHead>
								<TableHead>Actor</TableHead>
								<TableHead>Action</TableHead>
								<TableHead>IP</TableHead>
							</TableRow>
						</TableHeader>
						<TableBody>
							{rows.map((event) => (
								<AuditRow key={event.id} event={event} locale={locale} />
							))}
						</TableBody>
					</Table>
				</div>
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

function AuditRow({ event, locale }: { event: AuditEvent; locale: string }) {
	const [open, setOpen] = useState(false)
	const entries = auditDetailEntries(event.detail)
	const Chevron = open ? ChevronDownIcon : ChevronRightIcon

	return (
		<Fragment>
			<TableRow>
				<TableCell>
					<Button
						variant="ghost"
						size="icon-xs"
						aria-label={open ? "Hide details" : "Show details"}
						aria-expanded={open}
						onClick={() => setOpen((current) => !current)}
					>
						<Chevron />
					</Button>
				</TableCell>
				<TableCell className="whitespace-nowrap num">
					{event.createdAt ? formatDateTime(event.createdAt, locale) : ""}
				</TableCell>
				<TableCell>
					{event.actorName || event.actorEmail ? (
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
					)}
				</TableCell>
				<TableCell className="whitespace-normal">
					{describeAuditEvent(event)}
				</TableCell>
				<TableCell className="text-muted-foreground num">
					{event.ip ?? ""}
				</TableCell>
			</TableRow>
			{open && (
				<TableRow>
					<TableCell />
					<TableCell colSpan={4} className="whitespace-normal">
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
					</TableCell>
				</TableRow>
			)}
		</Fragment>
	)
}
