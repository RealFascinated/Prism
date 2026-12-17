export type FixtureKind = "web" | "player";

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
const BATCH_SIZE = 50;
const RETRIED_BATCH_EVERY = 7;
const HOSTS = ["example.com", "news.example", "shop.example"];

/**
 * Deterministic 32-bit generator (mulberry32) so every run of a fixture with the same seed is identical.
 *
 * @param seed starting state
 * @returns a function returning floats in [0, 1)
 */
export function createRandom(seed: number): () => number {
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

export const PAGE_PROJECT = "alpha";
export const PAGE_LOBBY_SERVER = "0190d7c2-6b1e-7a3f-8c00-000000000001";
export const PAGE_SURVIVAL_SERVER = "0190d7c2-6b1e-7a3f-8c00-000000000002";
export const PAGE_PROXY_SERVER = "0190d7c2-6b1e-7a3f-8c00-0000000000f0";
export const PAGE_START_MS = Date.parse("2026-01-01T00:00:00Z");
export const DAY_MS = 24 * 60 * MINUTE_MS;
export const HOUR_MS = 60 * MINUTE_MS;
export const WEB_GAP_MS = 30 * MINUTE_MS;

/**
 * What a page fixture must yield, written by hand from its events. Only the figures a page card shows are listed.
 */
export interface PageExpectation {
	/** Distinct player actors across the whole fixture. */
	players?: number;
	/** Players with an event on each UTC day, keyed by day number from the fixture start. */
	dauByDay?: Record<number, number>;
	/** Web visits, split where two events of one actor are 30 minutes apart or more. */
	webVisits?: number;
	/** Players whose first event falls on day 0, and how many of them have an event on day 7. */
	d7?: { entrants: number; returned: number };
	/** Backend players per server partition, the figure a server-scoped page card shows. */
	playersByServer?: Record<string, number>;
}

export interface PageFixture {
	name: string;
	events: FixtureEvent[];
	expected: PageExpectation;
}

/**
 * Builds one page fixture event. Player events carry their server as partition and as the `server` property, the
 * way the Paper and Velocity plugins send them; web events have neither.
 *
 * @param kind the actor kind
 * @param actor the opaque actor ID
 * @param name the event name, `network.*` for the proxy stream and `player.*` for the backend stream
 * @param at event time in epoch milliseconds
 * @param received receipt time in epoch milliseconds
 * @param server the reporting server, or undefined for web events
 * @param properties extra properties of the event
 * @returns the fixture event
 */
function pageEvent(
	kind: FixtureKind,
	actor: string,
	name: string,
	at: number,
	received: number,
	server?: string,
	properties: Record<string, string> = {},
): FixtureEvent {
	return {
		project: PAGE_PROJECT,
		kind,
		actor,
		name,
		at,
		received,
		...(server === undefined ? {} : { partition: server }),
		properties: server === undefined ? properties : { server, ...properties },
		batch: "",
	};
}

/**
 * A backend-only player: one join and one quit on the lobby, ten minutes apart.
 */
const directFixture: PageFixture = {
	name: "direct",
	events: [
		pageEvent("player", "direct-1", "player.join", PAGE_START_MS, PAGE_START_MS + 500, PAGE_LOBBY_SERVER),
		pageEvent("player", "direct-1", "player.quit", PAGE_START_MS + 10 * MINUTE_MS, PAGE_START_MS + 10 * MINUTE_MS + 500,
			PAGE_LOBBY_SERVER, { reason: "disconnect" }),
	],
	expected: { players: 1, dauByDay: { 0: 1 } },
};

/**
 * A proxy-only player: the proxy reports a join to the lobby, a switch to survival after five minutes and a quit
 * after twenty minutes. The backends send nothing.
 */
const proxyOnlyFixture: PageFixture = {
	name: "proxy-only",
	events: [
		pageEvent("player", "proxy-1", "network.join", PAGE_START_MS, PAGE_START_MS + 500, PAGE_PROXY_SERVER,
			{ to_server: "lobby" }),
		pageEvent("player", "proxy-1", "network.switch", PAGE_START_MS + 5 * MINUTE_MS,
			PAGE_START_MS + 5 * MINUTE_MS + 500, PAGE_PROXY_SERVER, { from_server: "lobby", to_server: "survival" }),
		pageEvent("player", "proxy-1", "network.quit", PAGE_START_MS + 20 * MINUTE_MS,
			PAGE_START_MS + 20 * MINUTE_MS + 500, PAGE_PROXY_SERVER, { from_server: "survival", reason: "disconnect" }),
	],
	expected: { players: 1, dauByDay: { 0: 1 } },
};

/**
 * A proxied player whose backend reports the same visits as the proxy, plus a backend-only player on survival.
 * Both streams name the same actor kind, so the player counts once.
 */
const combinedFixture: PageFixture = {
	name: "combined",
	events: [
		pageEvent("player", "both-1", "network.join", PAGE_START_MS, PAGE_START_MS + 500, PAGE_PROXY_SERVER,
			{ to_server: "lobby" }),
		pageEvent("player", "both-1", "player.join", PAGE_START_MS, PAGE_START_MS + 500, PAGE_LOBBY_SERVER),
		pageEvent("player", "both-1", "network.switch", PAGE_START_MS + 10 * MINUTE_MS,
			PAGE_START_MS + 10 * MINUTE_MS + 500, PAGE_PROXY_SERVER, { from_server: "lobby", to_server: "survival" }),
		pageEvent("player", "both-1", "player.quit", PAGE_START_MS + 10 * MINUTE_MS, PAGE_START_MS + 10 * MINUTE_MS + 500,
			PAGE_LOBBY_SERVER, { reason: "disconnect" }),
		pageEvent("player", "both-1", "player.join", PAGE_START_MS + 10 * MINUTE_MS, PAGE_START_MS + 10 * MINUTE_MS + 500,
			PAGE_SURVIVAL_SERVER),
		pageEvent("player", "both-1", "network.quit", PAGE_START_MS + 20 * MINUTE_MS,
			PAGE_START_MS + 20 * MINUTE_MS + 500, PAGE_PROXY_SERVER, { from_server: "survival", reason: "disconnect" }),
		pageEvent("player", "both-1", "player.quit", PAGE_START_MS + 20 * MINUTE_MS, PAGE_START_MS + 20 * MINUTE_MS + 500,
			PAGE_SURVIVAL_SERVER, { reason: "disconnect" }),
		pageEvent("player", "backend-2", "player.join", PAGE_START_MS + HOUR_MS, PAGE_START_MS + HOUR_MS + 500,
			PAGE_SURVIVAL_SERVER),
		pageEvent("player", "backend-2", "player.quit", PAGE_START_MS + HOUR_MS + 10 * MINUTE_MS,
			PAGE_START_MS + HOUR_MS + 10 * MINUTE_MS + 500, PAGE_SURVIVAL_SERVER, { reason: "disconnect" }),
	],
	expected: {
		players: 2,
		dauByDay: { 0: 2 },
		playersByServer: { [PAGE_LOBBY_SERVER]: 1, [PAGE_SURVIVAL_SERVER]: 2 },
	},
};

/**
 * Two web visitors: the first returns after 10 minutes (same visit) and again after two hours (a new visit); the
 * second visits once.
 */
const webFixture: PageFixture = {
	name: "web",
	events: [
		pageEvent("web", "visitor-1", "page_view", PAGE_START_MS, PAGE_START_MS + 500),
		pageEvent("web", "visitor-1", "page_view", PAGE_START_MS + 10 * MINUTE_MS, PAGE_START_MS + 10 * MINUTE_MS + 500),
		pageEvent("web", "visitor-1", "page_view", PAGE_START_MS + 2 * HOUR_MS, PAGE_START_MS + 2 * HOUR_MS + 500),
		pageEvent("web", "visitor-2", "page_view", PAGE_START_MS + HOUR_MS, PAGE_START_MS + HOUR_MS + 500),
	],
	expected: { webVisits: 3 },
};

/**
 * Two players join on day 0. One returns on day 7 and the other never does, so day 7 gives 1 of 2.
 */
const d7Fixture: PageFixture = {
	name: "d7",
	events: [
		pageEvent("player", "d7-stayed", "player.join", PAGE_START_MS, PAGE_START_MS + 500, PAGE_LOBBY_SERVER),
		pageEvent("player", "d7-stayed", "player.quit", PAGE_START_MS + 10 * MINUTE_MS, PAGE_START_MS + 10 * MINUTE_MS + 500,
			PAGE_LOBBY_SERVER, { reason: "disconnect" }),
		pageEvent("player", "d7-returned", "player.join", PAGE_START_MS + HOUR_MS, PAGE_START_MS + HOUR_MS + 500,
			PAGE_LOBBY_SERVER),
		pageEvent("player", "d7-returned", "player.quit", PAGE_START_MS + HOUR_MS + 10 * MINUTE_MS,
			PAGE_START_MS + HOUR_MS + 10 * MINUTE_MS + 500, PAGE_LOBBY_SERVER, { reason: "disconnect" }),
		pageEvent("player", "d7-returned", "player.join", PAGE_START_MS + 7 * DAY_MS + HOUR_MS,
			PAGE_START_MS + 7 * DAY_MS + HOUR_MS + 500, PAGE_LOBBY_SERVER),
		pageEvent("player", "d7-returned", "player.quit", PAGE_START_MS + 7 * DAY_MS + HOUR_MS + 10 * MINUTE_MS,
			PAGE_START_MS + 7 * DAY_MS + HOUR_MS + 10 * MINUTE_MS + 500, PAGE_LOBBY_SERVER, { reason: "disconnect" }),
	],
	expected: { players: 2, d7: { entrants: 2, returned: 1 } },
};

/**
 * A player whose join arrives two hours late: it counts on the day it happened, not the day it was received.
 */
const lateFixture: PageFixture = {
	name: "late",
	events: [
		pageEvent("player", "late-on-time", "player.join", PAGE_START_MS, PAGE_START_MS + 500, PAGE_LOBBY_SERVER),
		pageEvent("player", "late-on-time", "player.quit", PAGE_START_MS + 10 * MINUTE_MS,
			PAGE_START_MS + 10 * MINUTE_MS + 500, PAGE_LOBBY_SERVER, { reason: "disconnect" }),
		pageEvent("player", "late-arrival", "player.join", PAGE_START_MS + DAY_MS + 5 * MINUTE_MS,
			PAGE_START_MS + DAY_MS + 2 * HOUR_MS, PAGE_LOBBY_SERVER),
	],
	expected: { players: 2, dauByDay: { 0: 1, 1: 1 } },
};

export const PAGE_FIXTURES: readonly PageFixture[] = [
	directFixture,
	proxyOnlyFixture,
	combinedFixture,
	webFixture,
	d7Fixture,
	lateFixture,
];
