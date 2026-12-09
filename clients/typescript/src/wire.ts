export interface IngestEvent {
	event_name: string
	timestamp?: string
	value?: number
	actor_id?: string
	properties?: Record<string, string | number | boolean>
}

export interface IngestRequest {
	batch_id: string
	sent_at: string
	events: IngestEvent[]
}

export interface RejectedEvent {
	index?: number
	code?: string
	message?: string
}

export interface IngestResponse {
	accepted?: number
	rejected?: RejectedEvent[]
}
