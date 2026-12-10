export type PrismErrorReason =
	| "queue_full"
	| "batch_rejected"
	| "retries_exhausted"
	| "point_rejected"
	| "closed"
	| "queued_after_close"
	| "too_many_properties"
	| "invalid_metric"
	| "metric_series_overflow"

/** A problem the client could not resolve by itself. Lost points are reported only through this. */
export interface PrismError {
	reason: PrismErrorReason
	message: string
	/** HTTP status of the failing response, or 0 when there was none. */
	statusCode: number
	/** How many points were lost because of this error. */
	pointCount: number
	/**
	 * Name of the point for `queue_full`, `queued_after_close`, `too_many_properties` and `point_rejected`,
	 * and of the metric for `invalid_metric` and `metric_series_overflow` (warnings, `pointCount` is 0).
	 */
	pointName?: string
	cause?: unknown
}
