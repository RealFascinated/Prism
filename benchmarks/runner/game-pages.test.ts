import { describe, expect, test } from "bun:test";
import {
	DAY_MS,
	PAGE_FIXTURES,
	PAGE_LOBBY_SERVER,
	PAGE_PROJECT,
	PAGE_START_MS,
	type PageFixture,
	WEB_GAP_MS,
} from "../games/minecraft/actors.ts";

/**
 * The structured query of one curated page, as the frontend builds it (`frontend/src/lib/queries`) with the range
 * already resolved. Only the shapes the pages use are listed.
 */
type PageShape = Record<string, unknown> & { source: string };

const range = {
	from: new Date(PAGE_START_MS).toISOString(),
	to: new Date(PAGE_START_MS + 8 * DAY_MS).toISOString(),
};

/**
 * The player scope of a page: the kind and, for a server-scoped page, the filter that keeps that server's players.
 *
 * @param serverId the server the page is scoped to, or undefined for the network
 */
function playerScope(serverId?: string): Record<string, unknown> {
	return {
		source: "actors",
		actor_kind: "player",
		...(serverId === undefined ? {} : { filters: [{ property: "server", op: "eq", value: serverId }] }),
	};
}

/**
 * The request shapes of the Network, Players, Retention, Domains and Servers pages.
 *
 * @param serverId the server the page is scoped to, or undefined for the network
 */
function pageShapes(serverId?: string): Record<string, PageShape> {
	return {
		presenceSeries: { ...range, ...playerScope(serverId), presence: { measure: "presence_series" }, interval: "auto" },
		retainedReach: { ...range, ...playerScope(serverId), presence: { measure: "retained_reach" } },
		dailyActive: {
			...range,
			...playerScope(serverId),
			metrics: [{ key: "dau", aggregation: "dau" }],
			interval: "1d",
		},
		sessionTotals: {
			...range,
			...playerScope(serverId),
			metrics: [{ key: "sessions", aggregation: "sessions" }],
		},
		cohortRetention: {
			...range,
			...playerScope(serverId),
			metrics: [
				{ key: "cohort_size", aggregation: "cohort_size" },
				{ key: "retained_actors", aggregation: "retained_actors" },
				{ key: "retention", aggregation: "retention" },
			],
			horizon_days: [7],
		},
		retentionMatrix: {
			...range,
			...playerScope(serverId),
			aggregation: "retention_curve",
			cohort_matrix: { period: "day", variant: "exact", horizon_days: 7, minimum_cohort: 20 },
		},
		returnInterval: { ...range, ...playerScope(serverId), aggregation: "average_return_interval" },
	};
}

/**
 * The actor player IDs of a fixture, the way the actors source counts them.
 *
 * @param fixture the page fixture
 */
function playerIds(fixture: PageFixture): Set<string> {
	return new Set(fixture.events.filter((event) => event.kind === "player").map((event) => event.actor));
}

/**
 * Distinct players per UTC day, counted by event time: a late event counts on the day it happened.
 *
 * @param fixture the page fixture
 */
function dauByDay(fixture: PageFixture): Record<number, number> {
	const actorsByDay = new Map<number, Set<string>>();
	for (const event of fixture.events.filter((candidate) => candidate.kind === "player")) {
		const day = Math.floor((event.at - PAGE_START_MS) / DAY_MS);
		const actors = actorsByDay.get(day) ?? new Set<string>();
		actors.add(event.actor);
		actorsByDay.set(day, actors);
	}
	return Object.fromEntries([...actorsByDay].map(([day, actors]) => [day, actors.size]));
}

/**
 * Web visits: one visit per actor, split wherever two of its events are 30 minutes apart or more.
 *
 * @param fixture the page fixture
 */
function webVisits(fixture: PageFixture): number {
	const timesByActor = new Map<string, number[]>();
	for (const event of fixture.events.filter((candidate) => candidate.kind === "web")) {
		timesByActor.set(event.actor, [...(timesByActor.get(event.actor) ?? []), event.at]);
	}
	let visits = 0;
	for (const times of timesByActor.values()) {
		const sorted = [...times].sort((first, second) => first - second);
		visits += 1 + sorted.slice(1).filter((time, index) => time - sorted[index] >= WEB_GAP_MS).length;
	}
	return visits;
}

/**
 * The D7 cohort of day 0: players whose first event is on day 0, and how many of them have an event on day 7.
 *
 * @param fixture the page fixture
 */
function d7Cohort(fixture: PageFixture): { entrants: number; returned: number } {
	const firstDayByActor = new Map<string, number>();
	const daysByActor = new Map<string, Set<number>>();
	for (const event of fixture.events.filter((candidate) => candidate.kind === "player")) {
		const day = Math.floor((event.at - PAGE_START_MS) / DAY_MS);
		firstDayByActor.set(event.actor, Math.min(firstDayByActor.get(event.actor) ?? day, day));
		daysByActor.set(event.actor, (daysByActor.get(event.actor) ?? new Set<number>()).add(day));
	}
	const entrants = [...firstDayByActor].filter(([, firstDay]) => firstDay === 0).map(([actor]) => actor);
	const returned = entrants.filter((actor) => daysByActor.get(actor)?.has(7)).length;
	return { entrants: entrants.length, returned };
}

/**
 * Players per server partition, counted from backend events only (proxy events carry the proxy's own server ID).
 *
 * @param fixture the page fixture
 */
function playersByServer(fixture: PageFixture): Record<string, number> {
	const actorsByServer = new Map<string, Set<string>>();
	for (const event of fixture.events.filter((candidate) => candidate.name.startsWith("player.") && candidate.partition)) {
		const server = event.partition as string;
		actorsByServer.set(server, (actorsByServer.get(server) ?? new Set<string>()).add(event.actor));
	}
	return Object.fromEntries([...actorsByServer].map(([server, actors]) => [server, actors.size]));
}

describe("hand-checked page fixtures", () => {
	for (const fixture of PAGE_FIXTURES) {
		test(`${fixture.name} yields the figures written by hand`, () => {
			const { expected } = fixture;
			if (expected.players !== undefined) {
				expect(playerIds(fixture).size).toBe(expected.players);
			}
			if (expected.dauByDay !== undefined) {
				expect(dauByDay(fixture)).toEqual(expected.dauByDay);
			}
			if (expected.webVisits !== undefined) {
				expect(webVisits(fixture)).toBe(expected.webVisits);
			}
			if (expected.d7 !== undefined) {
				expect(d7Cohort(fixture)).toEqual(expected.d7);
			}
			if (expected.playersByServer !== undefined) {
				expect(playersByServer(fixture)).toEqual(expected.playersByServer);
			}
		});
	}

	test("every fixture event belongs to the page project and sits inside the query range", () => {
		for (const fixture of PAGE_FIXTURES) {
			for (const event of fixture.events) {
				expect(event.project).toBe(PAGE_PROJECT);
				expect(event.at).toBeGreaterThanOrEqual(PAGE_START_MS);
				expect(event.at).toBeLessThan(PAGE_START_MS + 8 * DAY_MS);
			}
		}
	});
});

describe("page query shapes", () => {
	test("network shapes never carry a server filter", () => {
		for (const [name, shape] of Object.entries(pageShapes())) {
			expect(shape.filters, name).toBeUndefined();
		}
	});

	test("a server-scoped page adds exactly one server filter to every player shape", () => {
		for (const [name, shape] of Object.entries(pageShapes(PAGE_LOBBY_SERVER))) {
			expect(shape.filters, name).toEqual([{ property: "server", op: "eq", value: PAGE_LOBBY_SERVER }]);
		}
	});

	test("every shape reads one source over a valid range", () => {
		for (const [name, shape] of Object.entries(pageShapes())) {
			expect(shape.source, name).toBe("actors");
			expect(shape.actor_kind, name).toBe("player");
			expect(Date.parse(shape.from as string)).toBeLessThan(Date.parse(shape.to as string));
		}
	});
});
