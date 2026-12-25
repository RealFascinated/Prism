type FixtureKind = "web" | "player";

export interface FixtureEvent {
	project: string;
	kind: FixtureKind;
	actor: string;
	name: string;
	at: number;
	received: number;
	partition?: string;
	properties?: Record<string, string | number | boolean>;
	batch: string;
}

export interface WebFixtureOptions {
	project: string;
	actorCount: number;
	seed: number;
	startAt: number;
}

export interface LifecycleFixtureOptions {
	project: string;
	actorCount: number;
	sessionsPerActor: number;
	servers: string[];
	seed: number;
	startAt: number;
}

const SECOND_MS = 1000;
const MINUTE_MS = 60 * SECOND_MS;
export const DAY_MS = 24 * 60 * MINUTE_MS;
const BATCH_SIZE = 50;
const RETRIED_BATCH_EVERY = 7;
const HOSTS = ["example.com", "news.example", "shop.example"];

/**
 * Deterministic 32-bit generator (mulberry32) so every run of a fixture with the same seed is identical.
 *
 * @param seed starting state
 * @returns a function returning floats in [0, 1)
 */
function createRandom(seed: number): () => number {
	let state = seed >>> 0;
	return () => {
		state = (state + 0x6d2b79f5) >>> 0;
		let mixed = state;
		mixed = Math.imul(mixed ^ (mixed >>> 15), mixed | 1);
		mixed ^= mixed + Math.imul(mixed ^ (mixed >>> 7), mixed | 61);
		return ((mixed ^ (mixed >>> 14)) >>> 0) / 4294967296;
	};
}

/**
 * Sparse web traffic: one to three visits per actor, some events without a join host, tied timestamps,
 * receipts that arrive out of order and batches that are retried. Actor IDs are synthetic and shared
 * with the lifecycle fixture, so the same opaque ID exists in two kinds.
 *
 * @param options project, size, seed and the first timestamp in epoch milliseconds
 * @returns events in arrival order, with duplicates from retried batches
 */
export function generateWebFixture(options: WebFixtureOptions): FixtureEvent[] {
	const random = createRandom(options.seed);
	const events: FixtureEvent[] = [];
	for (let actorIndex = 0; actorIndex < options.actorCount; actorIndex++) {
		const actor = `actor-${actorIndex}`;
		const visitCount = 1 + Math.floor(random() * 3);
		let cursor = options.startAt + Math.floor(random() * 30 * 24 * 60) * MINUTE_MS;
		for (let visit = 0; visit < visitCount; visit++) {
			const pageViews = 1 + Math.floor(random() * 2);
			for (let view = 0; view < pageViews; view++) {
				const tiedWithPrevious = view > 0 && actorIndex % 10 === 0;
				const at = tiedWithPrevious ? cursor : cursor + Math.floor(random() * 5 * MINUTE_MS);
				const received = at + Math.floor(random() * MINUTE_MS);
				const properties: Record<string, string> = {};
				if (random() >= 0.3) {
					properties.join_host = HOSTS[Math.floor(random() * HOSTS.length)];
				}
				events.push({
					project: options.project,
					kind: "web",
					actor,
					name: "page_view",
					at,
					received,
					properties,
					batch: "",
				});
				cursor = at;
			}
			cursor += 40 * MINUTE_MS;
		}
	}
	return assignBatches(events, options.project, "web", true);
}

/**
 * Dense lifecycle traffic: join, heartbeats every 30 seconds and quit on one of the given servers, with
 * quit-to-join gaps on both sides of the 60 second rejoin grace and a fifth of players without a name.
 *
 * @param options project, size, sessions per actor, server IDs, seed and the first timestamp in epoch milliseconds
 * @returns events in arrival order
 */
export function generateLifecycleFixture(options: LifecycleFixtureOptions): FixtureEvent[] {
	const random = createRandom(options.seed);
	const events: FixtureEvent[] = [];
	for (let actorIndex = 0; actorIndex < options.actorCount; actorIndex++) {
		const actor = `actor-${actorIndex}`;
		let cursor = options.startAt + Math.floor(random() * 60 * MINUTE_MS);
		for (let session = 0; session < options.sessionsPerActor; session++) {
			const server = options.servers[Math.floor(random() * options.servers.length)];
			const playerName = random() >= 0.2 ? { player_name: `player-${actorIndex}` } : {};
			events.push(lifecycleEvent(options, actor, server, "player.join", cursor, playerName));
			const heartbeatCount = 1 + Math.floor(random() * 120);
			for (let beat = 1; beat <= heartbeatCount; beat++) {
				const at = cursor + beat * 30 * SECOND_MS;
				events.push(lifecycleEvent(options, actor, server, "player.heartbeat", at, {}));
			}
			const quitAt = cursor + (heartbeatCount + 1) * 30 * SECOND_MS;
			events.push(lifecycleEvent(options, actor, server, "player.quit", quitAt, {}));
			const gapOptions = [45 * SECOND_MS, 60 * SECOND_MS, 61 * SECOND_MS, 10 * MINUTE_MS];
			cursor = quitAt + gapOptions[Math.floor(random() * gapOptions.length)];
		}
	}
	return assignBatches(events, options.project, "player", false);
}

/**
 * Builds one lifecycle event with its server partition.
 *
 * @param options fixture options supplying the project
 * @param actor opaque actor ID
 * @param server partition key of the server
 * @param name event name
 * @param at event time in epoch milliseconds
 * @param properties extra properties for this event
 * @returns the fixture event, received 500 ms after its event time
 */
function lifecycleEvent(
	options: LifecycleFixtureOptions,
	actor: string,
	server: string,
	name: string,
	at: number,
	properties: Record<string, string>,
): FixtureEvent {
	return {
		project: options.project,
		kind: "player",
		actor,
		name,
		at,
		received: at + 500,
		partition: server,
		properties,
		batch: "",
	};
}

/**
 * Splits events into batches of fixed size and optionally resends every seventh batch, as a client retry
 * would, so duplicate events carry the same batch ID.
 *
 * @param events events in arrival order
 * @param project project the batches belong to
 * @param kind kind the batches belong to
 * @param retryBatches whether to append duplicates of retried batches
 * @returns events with their batch IDs set, in arrival order
 */
function assignBatches(events: FixtureEvent[], project: string, kind: FixtureKind, retryBatches: boolean): FixtureEvent[] {
	const assigned: FixtureEvent[] = [];
	for (let start = 0, batchIndex = 0; start < events.length; start += BATCH_SIZE, batchIndex++) {
		const batchId = `${project}-${kind}-${batchIndex}`;
		const batch = events.slice(start, start + BATCH_SIZE).map((event) => ({ ...event, batch: batchId }));
		assigned.push(...batch);
		if (retryBatches && batchIndex % RETRIED_BATCH_EVERY === RETRIED_BATCH_EVERY - 1) {
			assigned.push(...batch);
		}
	}
	return assigned;
}
