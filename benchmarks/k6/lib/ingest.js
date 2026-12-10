import { Counter } from "k6/metrics";
import { buildBatch } from "./data.js";
import { keyHeaders } from "./auth.js";
import { currentStep } from "./ladder.js";
import { parse, sendJson } from "./http.js";

export const eventsSent = new Counter("events_sent");
export const eventsRejected = new Counter("events_rejected");

/**
 * Sends one batch to the ingest endpoint, tagged with the current ladder step. Events the validator rejected come
 * back inside a 200 response and are counted separately from request failures. `events_sent` counts only events in
 * requests the server answered with 200, so refused batches do not inflate the events-per-second figure.
 */
export function sendBatch({ batchSize, apiKey, origin, invalidRatio = 0 }) {
	const step = currentStep();
	const response = sendJson("POST", "/api/v1/ingest", buildBatch(batchSize, invalidRatio), keyHeaders(apiKey, origin), {
		tags: { step },
	});
	if (response.status === 200) {
		const body = parse(response);
		eventsSent.add(batchSize, { step });
		eventsRejected.add(body && body.rejected ? body.rejected.length : 0, { step });
	}
	return response;
}
