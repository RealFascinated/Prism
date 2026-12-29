/**
 * The actor benchmark over the real product path. History older than the ingest window is inserted straight into
 * `events`, so every materialized view fires; everything live goes through the ingest API of the released clients.
 *
 * usage: bun actors/bench.ts <command> [--dir D] [--label L] [--days 90] [--ccu 50] [--newcomers 200] [--seed 1]
 *   setup                          create the org, a minecraft project, its servers and a key
 *   history                          load history up to now; only before the actor summaries are built, live catches up later
 *   live --seconds N               send the live traffic in real time through the ingest API
 *   build                          wait until the player kind is published up to the present, and report how long it took
 *   cpu --seconds N                CPU of ClickHouse, Postgres and the backend, and the builder's share of the query log
 *   queries [--rounds 3] [--repeat 10] [--set variants] [--windows 1,7] [--to ms]
 *                                  latency and answers of the page queries, or of every other actor query, at 1, 7, 30 and 90 days
 *   ingest [--batches 400] [--repeat 1] [--senders 64]  ingest throughput and CPU per 1k events of a second, session-less project
 *   disk                           bytes on disk per table after merges settle
 * Results append to D/<label>-<command>.json.
 */
import { execFileSync } from "node:child_process";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { ApiClient } from "../seed/api-client.ts";
import { signIn } from "../seed/provisioner.ts";
import { BACKEND_NAMES, buildConnections, DAY, eventsBetween, type FixtureEvent } from "./visits.ts";

const API = process.env.BENCH_API_URL ?? "http://127.0.0.1:48080";
const CLICKHOUSE = "http://127.0.0.1:48123";
const WINDOWS = [1, 7, 30, 90];
const BATCH_EVENTS = 500;
const SOFTWARE = ["velocity", "paper", "paper", "paper"];
const SERVER_NAMES = ["proxy", ...BACKEND_NAMES];

const [command = "", ...rest] = process.argv.slice(2);
const flags = new Map<string, string>();
for (let index = 0; index < rest.length; index += 2) {
	flags.set(rest[index].replace(/^--/, ""), rest[index + 1]);
}
const numberFlag = (name: string, fallback: number) => Number(flags.get(name) ?? fallback);
const directory = flags.get("dir") ?? process.env.ACTORS_WORK_DIR ?? `${process.env.TMPDIR ?? "/tmp"}/actorbench`;
const label = flags.get("label") ?? "run";
const statePath = `${directory}/state.json`;

interface Target { projectId: string; key: string; servers: string[] }
interface State { main: Target; burst: Target; startMs: number; loadedUntil: number; ccu: number; newcomers: number; seed: number; days: number }

const state: State = existsSync(statePath) ? JSON.parse(readFileSync(statePath, "utf8")) : undefined;
const saveState = (next: State) => writeFileSync(statePath, JSON.stringify(next, null, "\t"), { mode: 0o600 });
const record = (result: unknown) => {
	const path = `${directory}/${label}-${command}.json`;
	const previous = existsSync(path) ? JSON.parse(readFileSync(path, "utf8")) : [];
	writeFileSync(path, JSON.stringify([...previous, { at: new Date().toISOString(), result }], null, "\t"));
	console.log(JSON.stringify(result, null, 1));
};
const sleep = (milliseconds: number) => new Promise((resolve) => setTimeout(resolve, milliseconds));

async function sql(statement: string, body?: string): Promise<string> {
	const response = await fetch(`${CLICKHOUSE}/?database=prism${body === undefined ? "" : `&query=${encodeURIComponent(statement)}`}`, {
		method: "POST",
		headers: { Authorization: `Basic ${Buffer.from("prism:prism").toString("base64")}` },
		body: body ?? statement,
	});
	const text = await response.text();
	if (!response.ok) {
		throw new Error(`${statement.slice(0, 150)}: ${text.slice(0, 500)}`);
	}
	return text.trim();
}

const postgres = (statement: string) => execFileSync("docker", ["exec", "prism-actors-postgres-1", "psql", "-U", "prism",
	"-d", "prism", "-At", "-c", statement]).toString().trim();

const uuidV7 = () => {
	const hex = Date.now().toString(16).padStart(12, "0") + "7" + crypto.randomUUID().replaceAll("-", "").slice(13);
	return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
};

const connectionsOf = (source: State) => buildConnections({ ccu: source.ccu, newcomersPerDay: source.newcomers, seed: source.seed,
	startMs: source.startMs, endMs: source.startMs + (source.days + 4) * DAY });

async function setup(): Promise<void> {
	const client = new ApiClient();
	await signIn(client);
	const org = await client.json<{ id: string }>("POST", "/api/v1/orgs", { name: "Actors", slug: "actors" });
	const target = async (slug: string): Promise<Target> => {
		const project = await client.json<{ id: string }>("POST", `/api/v1/orgs/${org.id}/projects`,
			{ name: slug, slug, type: "minecraft", retentionDays: 400 });
		const key = await client.json<{ key: string }>("POST", `/api/v1/projects/${project.id}/api-keys`, { name: "bench", kind: "SECRET" });
		const servers = SOFTWARE.map(uuidV7);
		await registerServers({ projectId: project.id, key: key.key, servers });
		return { projectId: project.id, key: key.key, servers };
	};
	const days = numberFlag("days", 90);
	const startMs = Date.now() - days * DAY;
	saveState({ main: await target("actors-main"), burst: await target("actors-burst"), startMs, loadedUntil: startMs, days,
		ccu: numberFlag("ccu", 50), newcomers: numberFlag("newcomers", 200), seed: numberFlag("seed", 1) });
}

async function registerServers(target: Target): Promise<void> {
	for (const [index, server] of target.servers.entries()) {
		const response = await fetch(`${API}/api/v1/servers/${server}/registration`, {
			method: "PUT",
			headers: { Authorization: `Bearer ${target.key}`, "Content-Type": "application/json" },
			body: JSON.stringify({ name: SERVER_NAMES[index], software: SOFTWARE[index], plugin_version: "1.0.0",
				game_version: index === 0 ? undefined : "1.21.5",
				proxy: index === 0 ? undefined : { id: target.servers[0], backend: SERVER_NAMES[index] } }),
		});
		if (!response.ok) {
			throw new Error(`registration ${response.status}: ${await response.text()}`);
		}
	}
}

/** Inserts the traffic from where the history stopped up to `until`, received 250 ms after it happened. Only for data the actor
 * summaries are not built from yet: it bypasses the ingest API, which numbers what is new. */
async function loadUntil(until: number): Promise<number> {
	const connections = connectionsOf(state);
	const step = DAY / 2 / Math.ceil(state.ccu / 100);
	let rows = 0;
	for (let from = state.loadedUntil; from < until; from += step) {
		const events = eventsBetween(connections, state.main.servers, from, Math.min(from + step, until));
		if (events.length === 0) {
			continue;
		}
		const body = events.map((event) => JSON.stringify({ project_id: state.main.projectId, event_name: event.name,
			timestamp: event.at / 1000, received_at: (event.at + 250) / 1000, actor_id: event.actor, actor_kind: "player",
			retention_days: 400, properties: event.properties })).join("\n");
		await sql("INSERT INTO events (project_id, event_name, timestamp, received_at, actor_id, actor_kind, retention_days, properties) "
			+ "SETTINGS async_insert = 0, max_insert_block_size = 1000000, max_partitions_per_insert_block = 1000 FORMAT JSONEachRow", body);
		rows += events.length;
	}
	state.loadedUntil = until;
	saveState(state);
	return rows;
}

const encode = (events: FixtureEvent[]): string => JSON.stringify(events.map((event) => ({
	event_name: event.name, timestamp: new Date(event.at).toISOString(), actor_kind: "player", actor_id: event.actor,
	properties: event.properties })));

/** Sends one batch whose events are already encoded, so that a throughput run measures the server and not this process. */
async function send(target: Target, events: string): Promise<void> {
	const response = await fetch(`${API}/api/v1/ingest`, {
		method: "POST",
		headers: { Authorization: `Bearer ${target.key}`, "Content-Type": "application/json" },
		body: `{"batch_id":"${crypto.randomUUID()}","sent_at":"${new Date().toISOString()}","events":${events}}`,
	});
	const body = await response.json() as { rejected?: unknown[] };
	if (!response.ok || (body.rejected?.length ?? 0) > 0) {
		throw new Error(`ingest ${response.status}: ${JSON.stringify(body).slice(0, 400)}`);
	}
}

/** Sends the traffic from where the fixture stopped up to `until` through the ingest API, late when it happened long ago. */
async function sendUntil(connections: ReturnType<typeof connectionsOf>, until: number): Promise<number> {
	let sent = 0;
	while (state.loadedUntil < until) {
		const to = Math.min(until, state.loadedUntil + DAY / 24);
		const events = eventsBetween(connections, state.main.servers, state.loadedUntil, to);
		const batches: Promise<void>[] = [];
		for (let index = 0; index < events.length; index += BATCH_EVENTS) {
			batches.push(send(state.main, encode(events.slice(index, index + BATCH_EVENTS))));
		}
		await Promise.all(batches);
		sent += events.length;
		state.loadedUntil = to;
		saveState(state);
	}
	return sent;
}

/** Sends every event at its own time, in the two-second batches of the released clients. The traffic is the fixture's. */
async function live(): Promise<void> {
	const connections = connectionsOf(state);
	const caughtUp = await sendUntil(connections, Date.now());
	await registerServers(state.main);
	const end = Date.now() + numberFlag("seconds", 300) * 1000;
	let sent = 0;
	while (Date.now() < end) {
		sent += await sendUntil(connections, Date.now());
		await sleep(2000);
	}
	console.log(`live: ${caughtUp} events sent late, ${sent} events sent as they happened`);
}

const kindRow = () => {
	const [builtAt, receiptUntil, revision] = postgres("SELECT extract(epoch from built_at), extract(epoch from receipt_until), published_revision "
		+ `FROM actor_kinds WHERE project_id = '${state.main.projectId}' AND kind = 'player'`).split("|");
	return { builtAt: Number(builtAt) * 1000, receiptUntil: Number(receiptUntil) * 1000, revision: Number(revision) };
};

async function build(): Promise<void> {
	const started = Date.now();
	while (kindRow().receiptUntil < Date.now() - 150_000) {
		if (Date.now() - started > 3_600_000) {
			throw new Error("the builder did not catch up in an hour");
		}
		await sleep(1000);
	}
	record({ caughtUpAfterSeconds: (Date.now() - started) / 1000, ...kindRow() });
}

const containerFile = (service: string, file: string) => {
	const id = execFileSync("docker", ["inspect", "-f", "{{.Id}}", `prism-actors-${service}-1`]).toString().trim();
	return readFileSync(`/sys/fs/cgroup/system.slice/docker-${id}.scope/${file}`, "utf8");
};
const containerCpu = (service: string) => Number(containerFile(service, "cpu.stat").match(/usage_usec (\d+)/)![1]) / 1e6;
const containerAnonymousMegabytes = (service: string) => Number(containerFile(service, "memory.stat").match(/^anon (\d+)/m)![1]) / 2 ** 20;
const backendPid = () => readFileSync(`${directory}/backend.pid`, "utf8").trim();
const backendCpu = () => {
	const fields = readFileSync(`/proc/${backendPid()}/stat`, "utf8").split(") ")[1].split(" ");
	return (Number(fields[11]) + Number(fields[12])) / 100;
};
const cpuNow = () => ({ clickhouse: containerCpu("clickhouse"), postgres: containerCpu("postgres"), backend: backendCpu() });
const round = (value: number, digits = 3) => Number(value.toFixed(digits));

async function cpu(): Promise<void> {
	const seconds = numberFlag("seconds", 300);
	const before = cpuNow();
	const from = Date.now();
	const revisionBefore = kindRow().revision;
	let peakClickhouse = 0;
	while (Date.now() < from + seconds * 1000) {
		peakClickhouse = Math.max(peakClickhouse, containerAnonymousMegabytes("clickhouse"));
		await sleep(1000);
	}
	const after = cpuNow();
	const elapsed = (Date.now() - from) / 1000;
	await sql("SYSTEM FLUSH LOGS");
	const statements = JSON.parse(await sql(`SELECT query_kind, arrayStringConcat(arraySort(arrayFilter(name -> startsWith(name, 'prism.') AND name NOT LIKE '%_mv', tables)), ' ') AS used,
		count() AS queries, sum(read_rows) AS rows, round(sum(ProfileEvents['UserTimeMicroseconds'] + ProfileEvents['SystemTimeMicroseconds']) / 1e6, 3) AS cpu_seconds,
		round(max(memory_usage) / 1048576, 1) AS peak_megabytes
		FROM system.query_log WHERE type = 'QueryFinish' AND event_time_microseconds BETWEEN fromUnixTimestamp64Milli(${from}) AND fromUnixTimestamp64Milli(${Date.now()})
		GROUP BY 1, 2 ORDER BY cpu_seconds DESC LIMIT 14 FORMAT JSON`)).data;
	const mutations = await sql(`SELECT count() FROM system.mutations WHERE create_time >= fromUnixTimestamp(${Math.floor(from / 1000)})`);
	const status = readFileSync(`/proc/${backendPid()}/status`, "utf8");
	const cores = { clickhouse: round((after.clickhouse - before.clickhouse) / elapsed, 4), postgres: round((after.postgres - before.postgres) / elapsed, 4),
		backend: round((after.backend - before.backend) / elapsed, 4) };
	record({ elapsed: round(elapsed), cores: { ...cores, total: round(cores.clickhouse + cores.postgres + cores.backend, 4) },
		publications: kindRow().revision - revisionBefore, mutations: Number(mutations), peakClickhouseAnonymousMb: round(peakClickhouse, 0),
		backendResidentMb: round(Number(status.match(/VmRSS:\s+(\d+)/)![1]) / 1024, 0), statements });
}

type Body = Record<string, unknown>;
const metrics = (...names: string[]) => ({ metrics: names.map((name) => ({ key: name, aggregation: name })) });

/** The requests the network, players, servers and retention pages send, by a short name. */
function pageQueries(from: string, to: string): Record<string, { path: string; body?: Body }> {
	const scope: Body = { source: "actors", actor_kind: "player", from, to };
	const query = (body: Body) => ({ path: "query", body: { ...scope, ...body } });
	const distributionFrom = new Date(Math.max(Date.parse(from), Date.parse(to) - 89 * DAY)).toISOString();
	const range = `from=${encodeURIComponent(from)}&to=${encodeURIComponent(to)}`;
	return {
		presence: query({ presence: { measure: "presence_series" }, interval: "auto" }),
		presenceByServer: query({ presence: { measure: "presence_series", group_by: "server" }, interval: "auto" }),
		presenceOneServer: query({ presence: { measure: "presence_series" }, interval: "auto", server_scope: state.main.servers[1] }),
		sessionTotals: query(metrics("sessions", "sessions_per_actor", "avg_session_ms", "median_session_ms")),
		dailyActives: query({ ...metrics("dau", "wau", "mau", "new_actors", "returning_actors"), interval: "1d" }),
		dailyPlaytime: query({ ...metrics("connected_ms", "active_ms"), interval: "1d" }),
		retention: query({ aggregation: "retention_curve", cohort_matrix: { period: "day", variant: "exact", horizon_days: 7, minimum_cohort: 1 } }),
		firstSessions: query({ from: distributionFrom, distribution: { measure: "first_session_ms_buckets" } }),
		playtimeRanking: { path: `actors/playtime-ranking?kind=player&${range}&limit=10` },
	};
}

/** Creates the saved segment the segment queries use, or finds the one an earlier run made. */
async function segmentId(client: ApiClient): Promise<string> {
	const path = `/api/v1/projects/${state.main.projectId}/segments`;
	const existing = await client.json<{ id: string; name: string }[]>("GET", path);
	const found = existing.find((segment) => segment.name === "Joined creative");
	return (found ?? await client.json<{ id: string }>("POST", path, { name: "Joined creative",
		predicate: { type: "property_equals", event_name: "player.join", property: "server", value: state.main.servers[3],
			from: new Date(state.startMs).toISOString().slice(0, 10), to: new Date(state.loadedUntil).toISOString().slice(0, 10) } })).id;
}

/** Every other actor query and variant: each scope, stream, split, distribution and membership the API accepts. */
function variantQueries(from: string, to: string, segment: string): Record<string, { path: string; body?: Body }> {
	const [proxy, lobby, , creative] = state.main.servers;
	const days = Math.round((Date.parse(to) - Date.parse(from)) / DAY);
	const query = (body: Body) => ({ path: "query", body: { source: "actors", actor_kind: "player", from, to, ...body } });
	const range = `from=${encodeURIComponent(from)}&to=${encodeURIComponent(to)}`;
	const daysAgo = (count: number) => new Date(Date.parse(to) - count * DAY).toISOString();
	const result: Record<string, { path: string; body?: Body }> = {};
	const dailies = metrics("dau", "wau", "mau", "stickiness", "new_actors", "returning_actors", "new_entries", "returning_entries");
	const sessions = metrics("sessions", "starters", "sessions_per_actor", "avg_session_ms", "median_session_ms");
	const lifecycle = metrics("connected_ms", "active_ms", "ccu", "pcu");
	for (const [scope, scoped] of Object.entries({ all: {}, lobby: { server_scope: lobby }, proxy: { server_scope: proxy } }) as [string, Body][]) {
		result[`dailies-${scope}`] = query({ ...dailies, interval: "1d", ...scoped });
		result[`sessions-${scope}`] = query({ ...sessions, ...scoped });
		result[`lifecycle-${scope}`] = query({ ...lifecycle, interval: "1d", ...scoped });
		result[`observed-${scope}`] = query({ ...metrics("first_seen", "last_seen"), ...scoped });
		result[`cohorts-${scope}`] = query({ ...metrics("cohort_size", "retained_actors", "retention", "churn"), interval: "1d", horizon_days: [1, 7, 30], ...scoped });
		result[`reach-${scope}`] = query({ presence: { measure: "retained_reach" }, ...scoped });
		result[`first-observed-${scope}`] = query({ presence: { measure: "first_observed_count" }, ...scoped });
		for (const membership of ["retained", "window"]) {
			for (const dimension of ["join_host", "server"]) {
				result[`acquisition-${dimension}-${membership}-${scope}`] = query({ presence: { measure: "acquisition_breakdown", membership }, acquisition_dimension: dimension, ...scoped });
			}
		}
		for (const measure of ["first_session_ms_buckets", "early_dropoff", "second_session_gap_ms", "playtime_ms_buckets", "activity_grid"]) {
			result[`${measure}-${scope}`] = query({ from: days > 89 ? daysAgo(89) : from, distribution: { measure }, ...scoped });
		}
		result[`playtime-ranking-${scope}`] = { path: `actors/playtime-ranking?kind=player&${range}&limit=50${scoped.server_scope ? `&server_scope=${scoped.server_scope}` : ""}` };
		result[`retention-ranking-${scope}`] = { path: `actors/retention-ranking?kind=player&acquisition_dimension=join_host&${range}&limit=50${scoped.server_scope ? `&server_scope=${scoped.server_scope}` : ""}` };
	}
	result["presence-proxy"] = query({ presence: { measure: "presence_series" }, interval: "auto", server_scope: proxy });
	result["presence-minute"] = query({ from: daysAgo(0.25), presence: { measure: "presence_series" }, interval: "1m" });
	result["presence-minute-servers"] = query({ from: daysAgo(0.25), presence: { measure: "presence_series", group_by: "server" }, interval: "1m" });
	for (const stream of ["backend", "network"]) {
		result[`dailies-stream-${stream}`] = query({ ...dailies, interval: "1d", stream });
		result[`sessions-stream-${stream}`] = query({ ...sessions, stream });
		result[`lifecycle-stream-${stream}`] = query({ ...lifecycle, interval: "1d", stream });
		result[`observed-stream-${stream}`] = query({ ...metrics("first_seen", "last_seen"), stream });
		result[`cohorts-stream-${stream}`] = query({ ...metrics("cohort_size", "retention"), interval: "1d", horizon_days: [7], stream });
	}
	result["cohorts-by-host"] = query({ ...metrics("cohort_size", "retention"), interval: "1d", horizon_days: [1, 7], acquisition_dimension: "join_host" });
	result["cohorts-one-host"] = query({ ...metrics("cohort_size", "retention"), interval: "1d", horizon_days: [7], acquisition_dimension: "join_host", acquisition_value: { present: true, value: "play.example.net" } });
	result["cohorts-no-host"] = query({ ...metrics("cohort_size", "retention"), interval: "1d", horizon_days: [7], acquisition_dimension: "join_host", acquisition_value: { present: false } });
	result["dailies-segment"] = query({ ...dailies, interval: "1d", segment });
	result["cohorts-segment"] = query({ ...metrics("cohort_size", "retention"), interval: "1d", horizon_days: [7], segment });
	result["observed-segment"] = query({ ...metrics("first_seen", "last_seen"), segment });
	for (const period of ["day", "week", "month"]) {
		for (const variant of ["exact", "rolling", "survival"]) {
			result[`matrix-${period}-${variant}`] = query({ aggregation: "retention_curve", cohort_matrix: { period, variant, horizon_days: 30, minimum_cohort: 1 } });
		}
	}
	for (const split of ["join_host", "server", "dropped_off"]) {
		result[`matrix-split-${split}`] = query({ aggregation: "retention_curve", cohort_matrix: { period: "week", variant: "exact", horizon_days: 14, minimum_cohort: 1, split } });
	}
	result["matrix-filtered"] = query({ aggregation: "retention_curve", cohort_matrix: { period: "week", variant: "rolling", horizon_days: 14, filters: [{ key: "server", value: lobby }, { key: "dropped_off", value: "stayed" }] } });
	result["matrix-lobby"] = query({ aggregation: "retention_curve", cohort_matrix: { period: "day", variant: "exact", horizon_days: 7, minimum_cohort: 1 }, server_scope: lobby });
	result["event-counts"] = query({ from: days > 89 ? daysAgo(89) : from, distribution: { measure: "event_count_per_actor_buckets", event_name: "player.join" } });
	result["event-streaks"] = query({ from: days > 89 ? daysAgo(89) : from, distribution: { measure: "event_streak_days_buckets", event_name: "player.join" } });
	result["sample"] = query({ from: daysAgo(1), sample: { event_name: "player.heartbeat", property: "ping_ms", acquisition_dimension: "join_host" } });
	result["segment-comparison"] = query({ segment_comparison: { baseline_day: daysAgo(10).slice(0, 10), baseline: { event_name: "network.join" },
		split: { event_name: "player.join", property: "server", value: creative } } });
	const connections = connectionsOf(state).filter((connection) => connection.start < Date.parse(to));
	const newest = connections[connections.length - 1].actor;
	const visits = new Map<string, number>();
	for (const connection of connections) {
		visits.set(connection.actor, (visits.get(connection.actor) ?? 0) + 1);
	}
	const busiest = [...visits].toSorted((first, second) => second[1] - first[1])[0][0];
	for (const [name, actor] of Object.entries({ newest, busiest })) {
		result[`player-activity-${name}`] = { path: `actors/players/${actor}/activity?${range}` };
		result[`profile-${name}`] = { path: `actors/profile?kind=player&id=${actor}` };
	}
	return result;
}

const percentile = (values: number[], share: number) => values.toSorted((first, second) => first - second)[Math.min(values.length - 1, Math.ceil(values.length * share) - 1)];

async function queries(): Promise<void> {
	const client = new ApiClient();
	await signIn(client);
	const variants = flags.get("set") === "variants";
	const windows = flags.get("windows")?.split(",").map(Number) ?? WINDOWS;
	const failures: string[] = [];
	const ask = async (request: { path: string; body?: Body }) => {
		const started = performance.now();
		const response = await client.request(request.body ? "POST" : "GET", `/api/v1/projects/${state.main.projectId}/${request.path}`, request.body);
		const answer = await response.json() as Body;
		if (response.status >= 500 || (!response.ok && !variants)) {
			failures.push(`${request.path} ${JSON.stringify(request.body)} -> ${response.status}`);
		}
		return { milliseconds: performance.now() - started, answer };
	};
	const segment = variants ? await segmentId(client) : "";
	const samples: Record<string, number[]> = {};
	const answers: Record<string, unknown> = {};
	const pinned = flags.get("to") === undefined ? undefined : Number(flags.get("to"));
	for (let pass = 0; pass < numberFlag("rounds", 3); pass++) {
		for (const days of windows) {
			const to = pinned ?? Date.now();
			const range = [new Date(to - days * DAY).toISOString(), new Date(to).toISOString()] as const;
			const requests = variants ? variantQueries(...range, segment) : pageQueries(...range);
			for (const [name, request] of Object.entries(requests)) {
				const key = `${name}/${days}d`;
				answers[key] = (await ask(request)).answer;
				for (let repeat = 0; repeat < numberFlag("repeat", 10); repeat++) {
					(samples[key] ??= []).push((await ask(request)).milliseconds);
				}
			}
		}
	}
	writeFileSync(`${directory}/${label}-answers.json`, JSON.stringify(answers, null, "\t"));
	const latency = Object.fromEntries(Object.entries(samples).map(([key, values]) => [key,
		{ p50: round(percentile(values, 0.5), 1), p95: round(percentile(values, 0.95), 1) }]));
	const overall = Object.fromEntries(windows.map((days) => {
		const values = Object.entries(samples).filter(([key]) => key.endsWith(`/${days}d`)).flatMap(([, list]) => list);
		return [`${days}d`, { p50: round(percentile(values, 0.5), 1), p95: round(percentile(values, 0.95), 1), samples: values.length }];
	}));
	record({ overall, latency });
	if (failures.length > 0) {
		throw new Error(`${failures.length} queries failed:\n${[...new Set(failures)].join("\n")}`);
	}
}

/** Replays one recent day of the fixture into the burst project as fast as the senders can; one insert waits for the server's flush window. */
async function ingest(): Promise<void> {
	const until = Date.now() - DAY;
	const events = eventsBetween(connectionsOf(state), state.burst.servers, until - DAY, until).slice(0, numberFlag("batches", 400) * BATCH_EVENTS);
	const encoded: string[] = [];
	for (let index = 0; index < events.length; index += BATCH_EVENTS) {
		encoded.push(encode(events.slice(index, index + BATCH_EVENTS)));
	}
	const repeat = numberFlag("repeat", 1);
	const batches = Array.from({ length: repeat }, () => encoded).flat();
	const sent = events.length * repeat;
	await registerServers(state.burst);
	const before = cpuNow();
	const started = performance.now();
	const latencies: number[] = [];
	let next = 0;
	await Promise.all(Array.from({ length: numberFlag("senders", 64) }, async () => {
		while (next < batches.length) {
			const batch = batches[next++];
			const sentAt = performance.now();
			await send(state.burst, batch);
			latencies.push(performance.now() - sentAt);
		}
	}));
	const seconds = (performance.now() - started) / 1000;
	await sleep(15_000);
	const after = cpuNow();
	const per1k = (service: "clickhouse" | "postgres" | "backend") => round(((after[service] - before[service]) * 1000) / (sent / 1000), 2);
	record({ events: sent, seconds: round(seconds, 2), eventsPerSecond: round(sent / seconds, 0),
		p50: round(percentile(latencies, 0.5), 1), p95: round(percentile(latencies, 0.95), 1),
		cpuMsPer1kEvents: { clickhouse: per1k("clickhouse"), postgres: per1k("postgres"), backend: per1k("backend") } });
}

async function disk(): Promise<void> {
	let previous = -1;
	for (;;) {
		const merging = Number(await sql("SELECT (SELECT count() FROM system.merges) + (SELECT count() FROM system.mutations WHERE NOT is_done)"));
		const parts = Number(await sql("SELECT count() FROM system.parts WHERE active AND database = 'prism'"));
		if (merging === 0 && parts === previous) {
			break;
		}
		previous = parts;
		await sleep(5000);
	}
	record(JSON.parse(await sql("SELECT table, sum(rows) AS rows, sum(bytes_on_disk) AS bytes, count() AS parts FROM system.parts "
		+ "WHERE active AND database = 'prism' GROUP BY table HAVING bytes > 100000 ORDER BY bytes DESC FORMAT JSON SETTINGS output_format_json_quote_64bit_integers = 0")).data);
}

const commands: Record<string, () => Promise<unknown>> = { setup, live, build, cpu, queries, ingest, disk,
	history: async () => console.log(`history: ${await loadUntil(Date.now())} rows`) };
if (!commands[command]) {
	throw new Error("unknown command, see the usage at the top of this file");
}
await commands[command]();
