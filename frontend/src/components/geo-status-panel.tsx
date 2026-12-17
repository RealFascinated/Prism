import type { components } from "@/api/schema"

type GeoStatus = components["schemas"]["GeoStatusResponse"]
type Availability = NonNullable<GeoStatus["availability"]>

const AVAILABILITY_HELP: Record<Availability, string> = {
	disabled: "Country lookup is turned off in the server settings.",
	"license key missing":
		"Set the MaxMind account id and license key to download the country database.",
	"not downloaded": "The country database has not been downloaded yet.",
	available: "Countries are resolved for new events.",
	expired:
		"The country database is too old to use. Countries are not resolved until it refreshes.",
}

/**
 * Shows whether country lookup is working, with the database build and the last refresh result. The MaxMind credit is
 * required wherever the GeoLite2 database is in use, so it lives here and in the deployment docs.
 */
export function GeoStatusPanel({ status }: { status: GeoStatus }) {
	return (
		<section aria-labelledby="geo-status-heading" className="space-y-2 text-sm">
			<h2 id="geo-status-heading" className="font-medium">
				Geography
			</h2>
			<dl className="grid grid-cols-[max-content_1fr] gap-x-4 gap-y-1">
				<dt className="text-muted-foreground">Status</dt>
				<dd>{status.availability}</dd>
				<dt className="text-muted-foreground">Edition</dt>
				<dd>{status.edition ?? "None"}</dd>
				<dt className="text-muted-foreground">Build date</dt>
				<dd>{formatInstant(status.buildDate)}</dd>
				<dt className="text-muted-foreground">Last refresh</dt>
				<dd>{formatInstant(status.lastRefresh)}</dd>
			</dl>
			<p className="text-muted-foreground">
				{status.availability ? AVAILABILITY_HELP[status.availability] : null}
			</p>
			{status.lastError ? (
				<p role="alert" className="text-destructive">
					Last refresh failed: {status.lastError}
				</p>
			) : null}
			<p className="text-muted-foreground">
				This product includes GeoLite2 data created by MaxMind
			</p>
		</section>
	)
}

function formatInstant(value: string | null | undefined): string {
	return value ? new Date(value).toLocaleString() : "Never"
}
