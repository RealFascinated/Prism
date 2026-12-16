import { describe, expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { generateLifecycleFixture, generateWebFixture, type FixtureEvent } from "../seed/actors.ts";

const VECTOR_PATH = resolve(import.meta.dir, "../../clients/test-vectors/actors.json");
const DAY_MS = 86_400_000;
const MINUTE_MS = 60_000;
const MAX_ENUMERATED_MS = 5_000_000;
const FIXTURE_START_MS = Date.parse("2026-01-01T00:00:00Z");

type Range = [number, number];

interface VectorEvent {
	project?: string;
	stream?: "proxy" | "backend";
	actor: string;
	name: string;
	at: number;
	received: number;
	partition?: string;
	properties?: Record<string, string | number | boolean>;
	expected?: string;
}

interface WireCase {
	name: string;
	project: string;
	kind: string;
	events: VectorEvent[];
	expected: { accepted: number; partialErrors: number; overflowedMetrics: number };
}

interface MembershipCase {
	name: string;
	project: string;
	kind: string;
	events: VectorEvent[];
	expected: Array<{ date: string; dau: number; wau: number; mau: number; stickiness: number | null }>;
}

interface CohortCase {
	name: string;
	project: string;
	kind: string;
	cohortDate: string;
	horizonDays: number;
	events: VectorEvent[];
	expected: Array<{ watermark: number; entrants: number; returned: number; settled: boolean; retention: number | null }>;
}

interface FirstTouchCase {
	name: string;
	project: string;
	kind: string;
	dimension: string;
	events: VectorEvent[];
	expected: { present: boolean; value?: string };
}

interface HealthVector {
	initialState: string;
	results: Record<string, string>;
	observations: Array<{ at: number; result: string }>;
	expectedTransitions: Array<{ at: number; state: string }>;
}

interface ConcurrencyCase {
	name: string;
	intervals: Range[];
	window: Range;
	expected: { peak: number };
}

interface SessionExpectation {
	actor: string;
	partition?: string;
	startAt: number;
	endAt: number;
	connectedRanges?: Range[];
	connectedMs?: number;
	spanMs: number;
	closed: boolean;
	reason: string | null;
	connectedByDay?: Record<string, number>;
	activeRanges?: Range[];
	activeMs?: number;
}

interface SessionCase {
	name: string;
	project: string;
	kind: string;
	watermark: number;
	events: VectorEvent[];
	expected: {
		sessions: SessionExpectation[];
		partitionConnectedMs?: Record<string, number>;
		actorConnectedMs?: Record<string, number>;
	};
}

interface NetworkExpectation {
	actor: string;
	source: "proxy" | "backend";
	startAt: number;
	endAt: number;
	connectedMs: number;
	reason: string;
}

interface VisitExpectation {
	actor: string;
	server: string;
	source: "proxy" | "backend";
	startAt: number;
	endAt: number;
	connectedMs: number;
}

interface TopologyCase {
	name: string;
	project: string;
	events: VectorEvent[];
	expected: {
		networkSessions: NetworkExpectation[];
		serverVisits: VisitExpectation[];
		distinctPlayers: number;
	};
}

interface ActorVectors {
	version: number;
	projects: Record<string, string>;
	rules: {
		maxTimestampAgeMs: number;
		maxTimestampFutureMs: number;
		webGapMs: number;
		latenessMs: number;
	};
	wireRejections: WireCase[];
	membership: MembershipCase[];
	cohorts: CohortCase[];
	firstTouch: FirstTouchCase[];
	health: HealthVector;
	concurrency: ConcurrencyCase[];
	sessions: SessionCase[];
	topology: TopologyCase[];
}

const vectors: ActorVectors = JSON.parse(readFileSync(VECTOR_PATH, "utf8"));

/**
 * Formats a UTC day as YYYY-MM-DD, the key used by the vector file.
 *
 * @param milliseconds any instant in epoch milliseconds
 * @returns the UTC calendar date containing that instant
 */
function dateKey(milliseconds: number): string {
	return new Date(milliseconds).toISOString().slice(0, 10);
}

/**
 * Moves a UTC calendar date by whole days.
 *
 * @param date date in YYYY-MM-DD form
 * @param days signed number of days
 * @returns the shifted date in YYYY-MM-DD form
 */
function addDays(date: string, days: number): string {
	return dateKey(Date.parse(`${date}T00:00:00Z`) + days * DAY_MS);
}

/**
 * Counts the milliseconds that are covered by the ranges and by the bounds at once, by visiting every
 * instant of the ranges' hull. Ranges are half-open, so an instant t is covered by [start, end) when
 * start <= t < end.
 *
 * @param ranges ranges whose covered instants are counted
 * @param within ranges that an instant must also fall inside
 * @returns the number of covered instants
 */
function coveredInstants(ranges: Range[], within: Range[] = ranges): number {
	if (ranges.length === 0) {
		return 0;
	}
	const lowest = Math.min(...ranges.map(([start]) => start));
	const highest = Math.max(...ranges.map(([, end]) => end));
	if (highest - lowest > MAX_ENUMERATED_MS) {
		throw new Error(`range ${lowest}..${highest} is too large to enumerate`);
	}
	const contains = ([start, end]: Range, instant: number): boolean => start <= instant && instant < end;
	let count = 0;
	for (let instant = lowest; instant < highest; instant++) {
		if (ranges.some((range) => contains(range, instant)) && within.some((range) => contains(range, instant))) {
			count++;
		}
	}
	return count;
}

/**
 * Splits connected ranges into milliseconds per UTC day.
 *
 * @param ranges half-open ranges in epoch milliseconds
 * @returns milliseconds keyed by UTC date
 */
function millisecondsByDay(ranges: Range[]): Record<string, number> {
	const totals: Record<string, number> = {};
	for (const [start, end] of ranges) {
		for (let instant = start; instant < end; instant++) {
			const day = Math.floor(instant / DAY_MS);
			const key = dateKey(day * DAY_MS);
			totals[key] = (totals[key] ?? 0) + 1;
		}
	}
	return totals;
}

/**
 * Returns the events that belong to the project a case is about. Events name a project only when it
 * differs from the case's project, so an event without one belongs to the case.
 *
 * @param events vector events of the case
 * @param project project the case is about
 * @returns the matching events in file order
 */
function eventsFor(events: VectorEvent[], project: string): VectorEvent[] {
	return events.filter((event) => (event.project ?? project) === project);
}

/**
 * Derives the rejection code of one wire event from the ingest rules.
 *
 * @param event the event as sent
 * @returns "accepted" or the wire name of the first rule the event breaks
 */
function wireOutcome(event: VectorEvent): string {
	if (event.actor === "") {
		return "invalid_actor_id";
	}
	const tooOld = event.at < event.received - vectors.rules.maxTimestampAgeMs;
	const tooFarAhead = event.at > event.received + vectors.rules.maxTimestampFutureMs;
	if (tooOld || tooFarAhead) {
		return "timestamp_out_of_window";
	}
	return "accepted";
}

describe("vector file", () => {
	test("is version 1 and names the projects every case uses", () => {
		expect(vectors.version).toBe(1);
		const used = new Set<string>();
		for (const caseEntry of [...vectors.wireRejections, ...vectors.membership, ...vectors.cohorts, ...vectors.sessions, ...vectors.topology]) {
			used.add(caseEntry.project);
		}
		for (const projectName of used) {
			expect(Object.keys(vectors.projects)).toContain(projectName);
		}
	});
});

describe("wire rejections", () => {
	for (const caseEntry of vectors.wireRejections) {
		test(caseEntry.name, () => {
			const outcomes = caseEntry.events.map(wireOutcome);
			expect(outcomes).toEqual(caseEntry.events.map((event) => event.expected));
			const accepted = outcomes.filter((outcome) => outcome === "accepted").length;
			const partialErrors = outcomes.length - accepted;
			expect(caseEntry.expected.accepted).toBe(accepted);
			expect(caseEntry.expected.partialErrors).toBe(partialErrors);
			expect(accepted + partialErrors).toBe(caseEntry.events.length);
			expect(caseEntry.expected.overflowedMetrics).toBeGreaterThanOrEqual(0);
		});
	}
});

describe("daily membership", () => {
	for (const caseEntry of vectors.membership) {
		test(caseEntry.name, () => {
			const activeByDate = new Map<string, Set<string>>();
			for (const event of eventsFor(caseEntry.events, caseEntry.project)) {
				const date = dateKey(event.at);
				const actors = activeByDate.get(date) ?? new Set<string>();
				actors.add(event.actor);
				activeByDate.set(date, actors);
			}
			const distinctOver = (endDate: string, windowDays: number): number => {
				const actors = new Set<string>();
				for (let offset = 0; offset < windowDays; offset++) {
					for (const actor of activeByDate.get(addDays(endDate, -offset)) ?? []) {
						actors.add(actor);
					}
				}
				return actors.size;
			};
			for (const expectation of caseEntry.expected) {
				const dau = activeByDate.get(expectation.date)?.size ?? 0;
				const wau = distinctOver(expectation.date, 7);
				const mau = distinctOver(expectation.date, 30);
				expect(expectation.dau).toBe(dau);
				expect(expectation.wau).toBe(wau);
				expect(expectation.mau).toBe(mau);
				if (mau === 0) {
					expect(expectation.stickiness).toBeNull();
				} else {
					expect(expectation.stickiness).toBeCloseTo(dau / mau, 9);
				}
			}
		});
	}
});

describe("cohort return", () => {
	for (const caseEntry of vectors.cohorts) {
		test(caseEntry.name, () => {
			const scoped = eventsFor(caseEntry.events, caseEntry.project);
			const returnDate = addDays(caseEntry.cohortDate, caseEntry.horizonDays);
			const settlementStart = Date.parse(`${returnDate}T00:00:00Z`) + DAY_MS + vectors.rules.latenessMs;
			for (const outcome of caseEntry.expected) {
				const seen = scoped.filter((event) => event.at < outcome.watermark);
				const firstByActor = new Map<string, number>();
				for (const event of seen) {
					const first = firstByActor.get(event.actor);
					if (first === undefined || event.at < first) {
						firstByActor.set(event.actor, event.at);
					}
				}
				const entrants = [...firstByActor.entries()].filter(([, first]) => dateKey(first) === caseEntry.cohortDate).map(([actor]) => actor);
				const returned = entrants.filter((actor) => seen.some((event) => event.actor === actor && dateKey(event.at) === returnDate));
				const settled = outcome.watermark >= settlementStart;
				expect(outcome.entrants).toBe(entrants.length);
				expect(outcome.returned).toBe(returned.length);
				expect(outcome.settled).toBe(settled);
				if (!settled || entrants.length === 0) {
					expect(outcome.retention).toBeNull();
				} else {
					expect(outcome.retention).toBeCloseTo(returned.length / entrants.length, 9);
				}
			}
		});
	}
});

describe("first touch", () => {
	for (const caseEntry of vectors.firstTouch) {
		test(caseEntry.name, () => {
			const ordered = eventsFor(caseEntry.events, caseEntry.project).sort((left, right) => {
				const byAt = left.at - right.at;
				if (byAt !== 0) {
					return byAt;
				}
				const byReceived = left.received - right.received;
				if (byReceived !== 0) {
					return byReceived;
				}
				return JSON.stringify(left.properties ?? {}).localeCompare(JSON.stringify(right.properties ?? {}));
			});
			const earliest = ordered[0];
			const value = earliest.properties?.[caseEntry.dimension];
			expect(caseEntry.expected.present).toBe(value !== undefined);
			if (value !== undefined) {
				expect(caseEntry.expected.value).toBe(value);
			}
		});
	}
});

describe("health transitions", () => {
	test("replaying the observations yields the expected transitions", () => {
		const transitions: Array<{ at: number; state: string }> = [];
		let state = vectors.health.initialState;
		for (const observation of vectors.health.observations) {
			const mapped = vectors.health.results[observation.result];
			if (mapped === undefined) {
				throw new Error(`no state for result ${observation.result}`);
			}
			if (mapped !== state) {
				transitions.push({ at: observation.at, state: mapped });
				state = mapped;
			}
		}
		expect(transitions).toEqual(vectors.health.expectedTransitions);
	});
});

describe("concurrency", () => {
	for (const caseEntry of vectors.concurrency) {
		test(caseEntry.name, () => {
			const [from, to] = caseEntry.window;
			let peak = 0;
			for (let instant = from; instant < to; instant++) {
				const concurrent = caseEntry.intervals.filter(([start, end]) => start <= instant && instant < end).length;
				peak = Math.max(peak, concurrent);
			}
			expect(caseEntry.expected.peak).toBe(peak);
		});
	}
});

describe("sessions", () => {
	for (const caseEntry of vectors.sessions) {
		test(caseEntry.name, () => {
			const sessions = caseEntry.expected.sessions;
			for (const [index, session] of sessions.entries()) {
				expect(session.spanMs).toBe(session.endAt - session.startAt);
				if (session.connectedRanges !== undefined) {
					const bounds: Range[] = [[session.startAt, session.endAt]];
					for (const [position, range] of session.connectedRanges.entries()) {
						expect(range[0]).toBeLessThan(range[1]);
						if (position > 0) {
							expect(session.connectedRanges[position - 1][1]).toBeLessThanOrEqual(range[0]);
						}
					}
					expect(coveredInstants(session.connectedRanges, bounds)).toBe(session.connectedMs);
					expect(session.connectedMs).toBeLessThanOrEqual(session.spanMs);
					if (session.connectedByDay !== undefined) {
						expect(millisecondsByDay(session.connectedRanges)).toEqual(session.connectedByDay);
					}
				}
				if (session.activeRanges !== undefined && session.connectedRanges !== undefined) {
					const activeMs = session.activeMs ?? -1;
					expect(coveredInstants(session.activeRanges, session.connectedRanges)).toBe(activeMs);
					expect(coveredInstants(session.activeRanges, [[session.startAt, session.endAt]])).toBe(activeMs);
				}
				if (caseEntry.kind === "web") {
					expect(session.connectedMs).toBeUndefined();
					const next = sessions[index + 1];
					const gapToNext = next !== undefined && next.actor === session.actor ? next.startAt - session.endAt : undefined;
					const closedByGap = gapToNext !== undefined && gapToNext >= vectors.rules.webGapMs;
					const closedByWatermark = caseEntry.watermark >= session.endAt + vectors.rules.webGapMs;
					expect(session.closed).toBe(closedByGap || closedByWatermark);
					expect(session.reason).toBe(closedByGap ? "gap" : session.closed ? "idle" : null);
				}
			}
			const actors = [...new Set(sessions.map((session) => session.actor))];
			if (caseEntry.expected.actorConnectedMs !== undefined) {
				for (const actor of actors) {
					const ranges = sessions
						.filter((session) => session.actor === actor && session.connectedRanges !== undefined)
						.flatMap((session) => session.connectedRanges ?? []);
					expect(coveredInstants(ranges)).toBe(caseEntry.expected.actorConnectedMs[actor]);
				}
			}
			if (caseEntry.expected.partitionConnectedMs !== undefined) {
				for (const [partition, expectedMs] of Object.entries(caseEntry.expected.partitionConnectedMs)) {
					const total = sessions
						.filter((session) => session.partition === partition)
						.reduce((sum, session) => sum + (session.connectedMs ?? 0), 0);
					expect(total).toBe(expectedMs);
				}
			}
		});
	}
});

describe("topology", () => {
	for (const caseEntry of vectors.topology) {
		test(caseEntry.name, () => {
			const { networkSessions, serverVisits, distinctPlayers } = caseEntry.expected;
			for (const session of networkSessions) {
				expect(session.connectedMs).toBeLessThanOrEqual(session.endAt - session.startAt);
			}
			for (const actor of new Set(networkSessions.map((session) => session.actor))) {
				const spans = networkSessions
					.filter((session) => session.actor === actor)
					.map((session): Range => [session.startAt, session.endAt]);
				const totalSpan = spans.reduce((sum, [start, end]) => sum + end - start, 0);
				expect(coveredInstants(spans)).toBe(totalSpan);
			}
			for (const visit of serverVisits) {
				expect(visit.connectedMs).toBe(visit.endAt - visit.startAt);
			}
			for (const visit of serverVisits.filter((candidate) => candidate.source === "backend")) {
				const proxyCovers = networkSessions.some(
					(session) =>
						session.actor === visit.actor &&
						session.source === "proxy" &&
						session.startAt < visit.endAt &&
						visit.startAt < session.endAt,
				);
				const backendNetwork = networkSessions.some(
					(session) =>
						session.actor === visit.actor &&
						session.source === "backend" &&
						session.startAt === visit.startAt &&
						session.endAt === visit.endAt,
				);
				expect(backendNetwork).toBe(!proxyCovers);
			}
			for (const visit of serverVisits) {
				const sameServer = serverVisits.filter((other) => other.actor === visit.actor && other.server === visit.server && other.source !== visit.source);
				for (const other of sameServer) {
					const overlaps = visit.startAt < other.endAt && other.startAt < visit.endAt;
					expect(overlaps).toBe(false);
				}
			}
			expect(new Set(networkSessions.map((session) => session.actor)).size).toBe(distinctPlayers);
		});
	}
});

describe("fixtures", () => {
	const fixtureOptions = { project: "beta", actorCount: 200, seed: 7, startAt: FIXTURE_START_MS };
	const web: FixtureEvent[] = generateWebFixture(fixtureOptions);
	const lifecycle: FixtureEvent[] = generateLifecycleFixture({
		project: "beta",
		actorCount: 200,
		sessionsPerActor: 3,
		servers: ["lobby", "survival"],
		seed: 7,
		startAt: FIXTURE_START_MS,
	});

	test("the same seed reproduces the same events", () => {
		expect(generateWebFixture(fixtureOptions)).toEqual(web);
	});

	test("web traffic is sparse, tied, reordered and retried", () => {
		expect(web.some((event) => event.properties?.join_host === undefined)).toBe(true);
		const tied = web.some((event, index) => index > 0 && event.actor === web[index - 1].actor && event.at === web[index - 1].at);
		expect(tied).toBe(true);
		const reordered = web.some((event, index) => index > 0 && event.received < web[index - 1].received);
		expect(reordered).toBe(true);
		const distinctEvents = new Set(web.map((event) => JSON.stringify(event))).size;
		expect(distinctEvents).toBeLessThan(web.length);
	});

	test("every event belongs to the requested project", () => {
		expect(web.every((event) => event.project === "beta")).toBe(true);
		expect(lifecycle.every((event) => event.project === "beta")).toBe(true);
	});

	test("the same opaque actor ID appears in both kinds", () => {
		expect(web.some((event) => event.actor === "actor-0" && event.kind === "web")).toBe(true);
		expect(lifecycle.some((event) => event.actor === "actor-0" && event.kind === "player")).toBe(true);
	});

	test("lifecycle gaps on both sides of the 60 second grace occur", () => {
		const gaps = new Set<number>();
		const quitByActor = new Map<string, number>();
		for (const event of lifecycle) {
			if (event.name === "player.quit") {
				quitByActor.set(event.actor, event.at);
			} else if (event.name === "player.join" && quitByActor.has(event.actor)) {
				gaps.add(event.at - (quitByActor.get(event.actor) ?? 0));
			}
		}
		expect(gaps.has(60 * 1000)).toBe(true);
		expect(gaps.has(61 * 1000)).toBe(true);
		expect(gaps.has(MINUTE_MS * 10)).toBe(true);
	});
});
