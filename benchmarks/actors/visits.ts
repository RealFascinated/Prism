/**
 * The deterministic traffic of the actor benchmark: one proxy and three backends seen by a pool of regular players and
 * a daily stream of newcomers. The same seed and anchor always give the same visits and events, whether they are bulk
 * loaded as history or sent live through the ingest API.
 */
const SECOND = 1_000;
const MINUTE = 60 * SECOND;
const HOUR = 60 * MINUTE;
export const DAY = 24 * HOUR;
const HEARTBEAT = 30 * SECOND;
const BACKEND_COUNT = 3;
export const BACKEND_NAMES = ["lobby", "survival", "creative"];
const HOSTS = ["play.example.net", "eu.example.net", "vote.example.net"];
const COUNTRIES = ["GB", "US", "DE", "FR", "BR"];

export interface FixtureOptions {
	/** Mean number of regular players online. */
	ccu: number;
	newcomersPerDay: number;
	seed: number;
	/** First millisecond of history. */
	startMs: number;
	/** Exclusive end of the traffic, past the live phase. */
	endMs: number;
}

export interface FixtureEvent {
	name: string;
	at: number;
	actor: string;
	properties: Record<string, string | number>;
}

interface Segment { backend: number; start: number; end: number }

interface Connection {
	actor: string;
	playerName: string;
	host: string;
	country: string;
	start: number;
	end: number;
	/** The servers died before sending the quits. */
	lost: boolean;
	segments: Segment[];
}

function createRandom(seed: number): () => number {
	let state = seed >>> 0;
	return () => {
		state = (state + 0x6d2b79f5) >>> 0;
		let mixed = Math.imul(state ^ (state >>> 15), state | 1);
		mixed ^= mixed + Math.imul(mixed ^ (mixed >>> 7), mixed | 61);
		return ((mixed ^ (mixed >>> 14)) >>> 0) / 4_294_967_296;
	};
}

export function buildConnections(options: FixtureOptions): Connection[] {
	const connections: Connection[] = [];
	const between = (random: () => number, low: number, high: number) => low + Math.floor(random() * (high - low));
	const addVisit = (random: () => number, actor: string, playerName: string, start: number, end: number) => {
		const host = HOSTS[between(random, 0, HOSTS.length)];
		const country = COUNTRIES[between(random, 0, COUNTRIES.length)];
		const pieces: [number, number][] = [];
		if (random() < 0.3) {
			const cut = start + between(random, Math.floor((end - start) * 0.25), Math.floor((end - start) * 0.75));
			pieces.push([start, cut], [cut + between(random, 5 * SECOND, 90 * SECOND), end]);
		} else {
			pieces.push([start, end]);
		}
		for (const [from, to] of pieces) {
			const first = between(random, 0, BACKEND_COUNT);
			const segments: Segment[] = [];
			if (random() < 0.4) {
				const moveAt = from + between(random, Math.floor((to - from) * 0.3), Math.floor((to - from) * 0.7));
				segments.push({ backend: first, start: from + 200, end: moveAt });
				segments.push({ backend: (first + 1 + between(random, 0, BACKEND_COUNT - 1)) % BACKEND_COUNT, start: moveAt + 150, end: to - 50 });
			} else {
				segments.push({ backend: first, start: from + 200, end: to - 50 });
			}
			connections.push({ actor, playerName, host, country, start: from, end: to, lost: random() < 0.01, segments });
		}
	};
	const actorId = (random: () => number) => {
		const hex = Array.from({ length: 32 }, () => between(random, 0, 16).toString(16)).join("");
		return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-4${hex.slice(13, 16)}-8${hex.slice(17, 20)}-${hex.slice(20)}`;
	};
	for (let index = 0; index < options.ccu * 5; index++) {
		const random = createRandom(options.seed * 1_000_003 + index);
		const actor = actorId(random);
		let cursor = options.startMs - between(random, 0, 9 * HOUR);
		while (cursor < options.endMs) {
			const end = cursor + between(random, 30 * MINUTE, 90 * MINUTE);
			if (cursor >= options.startMs) {
				addVisit(random, actor, `regular${index}`, cursor, end);
			}
			cursor = end + between(random, 5 * MINUTE, 8 * HOUR);
		}
	}
	const days = Math.ceil((options.endMs - options.startMs) / DAY);
	for (let day = 0; day < days; day++) {
		for (let index = 0; index < options.newcomersPerDay; index++) {
			const random = createRandom(options.seed * 7_000_003 + day * 100_003 + index);
			const actor = actorId(random);
			let start = options.startMs + day * DAY + between(random, 0, DAY);
			do {
				addVisit(random, actor, `new${day}x${index}`, start, start + between(random, 3 * MINUTE, 40 * MINUTE));
				start += DAY * between(random, 1, 8) + between(random, 0, 6 * HOUR);
			} while (random() < 0.3);
		}
	}
	return connections.sort((first, second) => first.start - second.start);
}

/**
 * Lists the events of every connection inside a window, in time order. All players of one server share its heartbeat
 * timer, as the released clients do.
 *
 * @param servers the registered server ids, the proxy first
 * @param from the first millisecond, inclusive
 * @param to the end, exclusive
 */
export function eventsBetween(connections: Connection[], servers: string[], from: number, to: number): FixtureEvent[] {
	const events: FixtureEvent[] = [];
	const add = (name: string, at: number, connection: Connection, layer: string, server: string, extra: Record<string, string | number>) => {
		if (at >= from && at < to) {
			events.push({ name, at, actor: connection.actor, properties: { player_uuid: connection.actor,
				player_name: connection.playerName, layer, server, ...extra } });
		}
	};
	const firstBeat = (start: number, offset: number) => Math.max(Math.ceil((Math.max(start + 1, from) - offset) / HEARTBEAT) * HEARTBEAT + offset, 0);
	for (const connection of connections) {
		if (connection.start >= to) {
			break;
		}
		if (connection.end < from) {
			continue;
		}
		const proxy = servers[0];
		const firstBackend = BACKEND_NAMES[connection.segments[0].backend];
		add("network.join", connection.start, connection, "proxy", proxy, { to_server: firstBackend, rejoin_grace_ms: 60_000,
			join_host: connection.host, platform: "java", version: 770 });
		for (let at = firstBeat(connection.start, 0); at < Math.min(connection.end, to); at += HEARTBEAT) {
			add("network.heartbeat", at, connection, "proxy", proxy, {});
		}
		connection.segments.forEach((segment, index) => {
			const server = servers[segment.backend + 1];
			const offset = (segment.backend + 1) * 7 * SECOND;
			add("player.join", segment.start, connection, "backend", server, { rejoin_grace_ms: 60_000 });
			if (index > 0) {
				add("network.switch", segment.start, connection, "proxy", proxy, {
					from_server: BACKEND_NAMES[connection.segments[index - 1].backend], to_server: BACKEND_NAMES[segment.backend] });
			}
			for (let at = firstBeat(segment.start, offset); at < Math.min(segment.end, to); at += HEARTBEAT) {
				const window = Math.min(HEARTBEAT, at - segment.start);
				add("player.heartbeat", at, connection, "backend", server, { active_ms: at % 7 === 0 ? 0 : window, window_ms: window, ping_ms: 20 + (at / 1000) % 90 });
			}
			if (!connection.lost || index < connection.segments.length - 1) {
				const window = Math.max(0, Math.min(segment.end - segment.start, (segment.end - offset) % HEARTBEAT));
				add("player.quit", segment.end, connection, "backend", server, { reason: "disconnected", active_ms: window, window_ms: window });
			}
		});
		if (!connection.lost) {
			add("network.quit", connection.end, connection, "proxy", proxy, { reason: "disconnected",
				from_server: BACKEND_NAMES[connection.segments[connection.segments.length - 1].backend] });
		}
	}
	return events.sort((first, second) => first.at - second.at);
}
