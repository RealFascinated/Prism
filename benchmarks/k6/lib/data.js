import { ENVIRONMENTS, EVENT_NAMES, PLATFORMS, REGIONS } from "./vocabulary.js";

const HEX = "0123456789abcdef";

function randomHex(length) {
	let text = "";
	for (let i = 0; i < length; i++) {
		text += HEX[Math.floor(Math.random() * 16)];
	}
	return text;
}

function pick(values) {
	return values[Math.floor(Math.random() * values.length)];
}

/** Power-law-ish index in [0, size): low indexes are far more likely, like real event frequencies. */
function skewedIndex(size) {
	return Math.floor(size * Math.random() ** 3);
}

/** A random RFC 4122 UUID v4, which is what the ingest API accepts as a `batch_id`. */
export function uuidV4() {
	const variant = HEX[8 + Math.floor(Math.random() * 4)];
	return `${randomHex(8)}-${randomHex(4)}-4${randomHex(3)}-${variant}${randomHex(3)}-${randomHex(12)}`;
}

/** One realistic event: skewed name and actor, flat properties; it omits the keys Prism sets itself. */
export function buildEvent() {
	const properties = {
		env: pick(ENVIRONMENTS),
		region: pick(REGIONS),
		platform: pick(PLATFORMS),
		version: `1.${Math.floor(Math.random() * 20)}.0`,
		node_id: `node-${Math.floor(Math.random() * 500)}`,
		account_name: `account-${Math.floor(Math.random() * 200000)}`,
		request_id: uuidV4(),
		level: 1 + Math.floor(Math.random() * 100),
		duration_ms: Math.round(Math.random() * 2000),
		success: Math.random() > 0.05,
	};
	if (Math.random() < 0.1) {
		properties.coupon = `SAVE${Math.floor(Math.random() * 50)}`;
	}
	return {
		event_name: EVENT_NAMES[skewedIndex(EVENT_NAMES.length)],
		timestamp: new Date().toISOString(),
		value: Math.random() < 0.66 ? Math.round(Math.random() * 10000) / 100 : undefined,
		...(Math.random() < 0.97
			? { actor_kind: "actor", actor_id: `actor-${skewedIndex(200000)}` } : {}),
		properties,
	};
}

/** Ways an event can fail validation; each one is rejected by a different check. */
const INVALID_MUTATIONS = [
	(event) => ({ ...event, event_name: "" }),
	(event) => ({ ...event, timestamp: new Date(Date.now() - 30 * 24 * 3600 * 1000).toISOString() }),
	(event) => ({ ...event, value: "not-a-number" }),
	(event) => ({ ...event, properties: { ...event.properties, ["k".repeat(200)]: 1 } }),
	(event) => ({ ...event, properties: { ...event.properties, nested: { deep: true } } }),
	(event) => ({ ...event, actor_kind: "actor", actor_id: "a".repeat(2000) }),
	(event) => ({ ...event, actor_id: "orphan" }),
	(event) => ({ ...event, actor_kind: "missing_kind", actor_id: "a" }),
	(event) => ({ ...event, actor_kind: "Actor", actor_id: "a" }),
];

/** An event that the validator rejects, picked at random from the failure kinds above. */
export function buildInvalidEvent() {
	return pick(INVALID_MUTATIONS)(buildEvent());
}

/** A batch of `size` events and how many of them were built by buildInvalidEvent. */
export function buildBatchWithInvalidCount(size, invalidRatio = 0) {
	const events = new Array(size);
	let invalidCount = 0;
	for (let i = 0; i < size; i++) {
		if (invalidRatio > 0 && Math.random() < invalidRatio) {
			events[i] = buildInvalidEvent();
			invalidCount++;
		} else {
			events[i] = buildEvent();
		}
	}
	return { batch: { batch_id: uuidV4(), sent_at: new Date().toISOString(), events }, invalidCount };
}

/** A batch of `size` events; `invalidRatio` of them are invalid on average. */
export function buildBatch(size, invalidRatio = 0) {
	return buildBatchWithInvalidCount(size, invalidRatio).batch;
}
