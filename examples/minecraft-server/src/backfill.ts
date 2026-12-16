import type { Config } from "./config.ts"
import { ServerSimulation, type TimedPoint } from "./simulation.ts"

const BATCH_SIZE = 500
const BACKFILL_STEP_SECONDS = 60
const WINDOW_MARGIN_SECONDS = 60

async function sendBatch(config: Config, points: TimedPoint[]): Promise<void> {
	const response = await fetch(`${config.baseUrl.replace(/\/+$/, "")}/v1/ingest`, {
		method: "POST",
		headers: {
			"Content-Type": "application/json",
			Authorization: `Bearer ${config.apiKey}`,
		},
		body: JSON.stringify({
			batch_id: crypto.randomUUID(),
			sent_at: new Date().toISOString(),
			events: points.map((point) => ({
				event_name: point.name,
				timestamp: point.timestamp.toISOString(),
				value: point.value,
				actor_kind: point.actorId === undefined ? undefined : "actor",
				actor_id: point.actorId,
				properties: point.properties,
			})),
		}),
	})
	if (!response.ok) {
		throw new Error(`Backfill batch failed with HTTP ${response.status}: ${await response.text()}`)
	}
}

/**
 * Sends history for the past `backfillHours` with real timestamps, then returns the simulations
 * so live ticks continue from where the history ended. The client queues points at the current
 * time only, so history goes straight to the ingest endpoint.
 */
export async function backfill(config: Config, simulations: ServerSimulation[]): Promise<void> {
	const end = Date.now()
	const start = end - config.backfillHours * 3600_000 + WINDOW_MARGIN_SECONDS * 1000
	let pending: TimedPoint[] = []
	let sent = 0
	for (let time = start; time <= end; time += BACKFILL_STEP_SECONDS * 1000) {
		for (const simulation of simulations) {
			pending.push(...simulation.step(new Date(time)))
		}
		while (pending.length >= BATCH_SIZE) {
			await sendBatch(config, pending.slice(0, BATCH_SIZE))
			pending = pending.slice(BATCH_SIZE)
			sent += BATCH_SIZE
		}
	}
	if (pending.length > 0) {
		await sendBatch(config, pending)
		sent += pending.length
	}
	console.log(`Backfilled ${sent} events for ${config.backfillHours}h`)
}
