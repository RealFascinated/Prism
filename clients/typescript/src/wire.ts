export interface IngestEvent {
	event_name: string
	timestamp?: string
	value?: number
	actor_kind?: string
	actor_id?: string
	properties?: Record<string, string | number | boolean>
	client_ip?: string
}

export interface IngestRequest {
	batch_id: string
	sent_at: string
	events: IngestEvent[]
	metrics?: IngestMetric[]
}

export interface RejectedEvent {
	index?: number
	code?: string
	message?: string
}

export interface RejectedMetric {
	index?: number
	code?: string
	message?: string
}

export interface IngestResponse {
	accepted?: number
	rejected?: RejectedEvent[]
	accepted_metrics: number
	overflowed_metrics: number
	rejected_metrics?: RejectedMetric[]
}

export type MetricKind = "counter" | "gauge" | "histogram"

export interface IngestHistogram {
	count: number
	sum: number
	min: number
	max: number
	zero: number
	buckets: Record<string, number>
}

export interface IngestMetric {
	name: string
	kind: MetricKind
	labels: Record<string, string>
	start: number
	end: number
	value?: number
	histogram?: IngestHistogram
}
