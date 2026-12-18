import { Counter } from "k6/metrics";
import { buildBatchWithInvalidCount } from "./data.js";
import { keyHeaders } from "./auth.js";
import { currentStep } from "./ladder.js";
import { parse, sendJson } from "./http.js";

export const eventsAccepted = new Counter("events_accepted");
export const eventsRejected = new Counter("events_rejected");
export const eventsRejectedActorContext = new Counter("events_rejected_actor_context");
export const eventsRejectedUnexpected = new Counter("events_rejected_unexpected");
export const eventsFailed = new Counter("events_failed");

const INVALID_EVENT_CODES = new Set([
	"invalid_event_name",
	"timestamp_out_of_window",
	"invalid_value",
	"invalid_property_key",
	"invalid_property_value",
	"invalid_actor_id",
	"invalid_actor_kind",
	"unknown_actor_kind",
]);

/**
 * Sends one batch to the ingest endpoint, tagged with the current ladder step. Every event is accounted as accepted,
 * rejected or failed: rejected events come back inside a 200 response and are split from accepted events so
 * throughput uses stored events, while failed events are those whose response was not a valid 200. Unexpected
 * rejections are any rejected items other than the deliberately invalid events of the mixed-invalid scenario.
 */
export function sendBatch({ batchSize, apiKey, origin, invalidRatio = 0 }) {
	const step = currentStep();
	const { batch, invalidCount } = buildBatchWithInvalidCount(batchSize, invalidRatio);
	const response = sendJson("POST", "/api/v1/ingest", batch, keyHeaders(apiKey, origin), {
		tags: { step },
	});
	if (response.status !== 200) {
		eventsFailed.add(batchSize, { step });
		return response;
	}
	const body = parse(response);
	if (!body || typeof body.accepted !== "number" || !Array.isArray(body.rejected)) {
		eventsFailed.add(batchSize, { step });
		eventsRejectedUnexpected.add(batchSize, { step });
		return response;
	}
	eventsAccepted.add(body.accepted, { step });
	eventsRejected.add(body.rejected.length, { step });
	eventsRejectedActorContext.add(
		body.rejected.filter((item) => item && item.code === "invalid_actor_context").length,
		{ step },
	);
	let expectedLeft = invalidCount;
	let unexpected = 0;
	for (const item of body.rejected) {
		if (expectedLeft > 0 && item && INVALID_EVENT_CODES.has(item.code)) {
			expectedLeft--;
		} else {
			unexpected++;
		}
	}
	const accounted = body.accepted + body.rejected.length;
	if (accounted > batchSize) {
		unexpected += accounted - batchSize;
	}
	eventsFailed.add(Math.max(0, batchSize - accounted), { step });
	eventsRejectedUnexpected.add(unexpected, { step });
	return response;
}
