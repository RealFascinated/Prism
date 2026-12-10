/**
 * The query shapes the dashboards send, grouped the way the scenarios run them. Every shape is a function from a time
 * range to a request body, so a scenario can cross each shape with each range.
 */

import { COUNTRIES, EVENT_NAMES } from "./vocabulary.js";

const HOUR_MS = 3600 * 1000;

export const RANGES = {
	"1h": HOUR_MS,
	"24h": 24 * HOUR_MS,
	"7d": 7 * 24 * HOUR_MS,
	"30d": 30 * 24 * HOUR_MS,
};

/** The `from`/`to` pair for a named range ending now. */
export function timeWindow(rangeName) {
	const to = new Date();
	return { from: new Date(to.getTime() - RANGES[rangeName]).toISOString(), to: to.toISOString() };
}

const EVENT = "page_view";
const TOP_EVENT_NAMES = EVENT_NAMES.slice(0, 5);

export const TIMESERIES = {
	count_auto: (window) => ({ event_name: EVENT, aggregation: "count", interval: "auto", ...window }),
	count_1h: (window) => ({ event_name: EVENT, aggregation: "count", interval: "1h", ...window }),
	count_1d: (window) => ({ event_name: EVENT, aggregation: "count", interval: "1d", ...window }),
};

export const GROUP_BY = {
	count_by_event: (window) => ({
		aggregation: "count",
		group_by: ["event_name"],
		filters: [{ property: "event_name", op: "in", value: TOP_EVENT_NAMES }],
		...window,
	}),
	count_by_country: (window) => ({ event_name: EVENT, aggregation: "count", group_by: ["country"], ...window }),
	count_by_version: (window) => ({ event_name: EVENT, aggregation: "count", group_by: ["version"], ...window }),
	count_by_server: (window) => ({ event_name: EVENT, aggregation: "count", group_by: ["server_id"], ...window }),
};

export const AGGREGATIONS = {
	unique_actors: (window) => ({ event_name: EVENT, aggregation: "unique_actors", interval: "auto", ...window }),
	p95_duration: (window) => ({ event_name: "api_request", aggregation: "p95", property: "duration_ms", interval: "auto", ...window }),
	avg_duration: (window) => ({ event_name: "api_request", aggregation: "avg", property: "duration_ms", interval: "auto", ...window }),
	first_seen: (window) => ({ event_name: EVENT, aggregation: "first_seen", interval: "1d", ...window }),
	last_seen: (window) => ({ event_name: EVENT, aggregation: "last_seen", interval: "1d", ...window }),
};

const TABLE_METRICS = [
	{ key: "events", aggregation: "count" },
	{ key: "actors", aggregation: "unique_actors" },
	{ key: "p95_duration", aggregation: "p95", property: "duration_ms" },
];

export const TABLES = {
	stat_total: (window) => ({
		event_name: EVENT,
		metrics: [{ key: "events", aggregation: "count" }],
		...window,
	}),
	top10_country: (window) => ({
		event_name: "api_request",
		group_by: ["country"],
		metrics: TABLE_METRICS,
		order_by: { by: "events", direction: "desc" },
		limit: 10,
		...window,
	}),
	top10_server: (window) => ({
		event_name: "api_request",
		group_by: ["server_id"],
		metrics: TABLE_METRICS,
		order_by: { by: "events", direction: "desc" },
		limit: 10,
		...window,
	}),
	first_last_seen_by_server: (window) => ({
		event_name: EVENT,
		group_by: ["server_id"],
		metrics: [
			{ key: "first", aggregation: "first_seen" },
			{ key: "last", aggregation: "last_seen" },
		],
		order_by: { by: "last", direction: "desc" },
		limit: 10,
		...window,
	}),
};

export const FILTERED = {
	filter_env_eq: (window) => ({
		event_name: EVENT,
		aggregation: "count",
		interval: "auto",
		filters: [{ property: "env", op: "eq", value: "prod" }],
		...window,
	}),
	filter_region_in_country: (window) => ({
		event_name: EVENT,
		aggregation: "count",
		group_by: ["country"],
		filters: [{ property: "region", op: "in", value: ["us-east", "eu-west"] }],
		...window,
	}),
	filter_duration_gt: (window) => ({
		event_name: "api_request",
		aggregation: "count",
		interval: "auto",
		filters: [{ property: "duration_ms", op: "gt", value: 1500 }],
		...window,
	}),
	filter_player_contains: (window) => ({
		event_name: EVENT,
		aggregation: "count",
		interval: "auto",
		filters: [{ property: "player_name", op: "starts_with", value: "player-12" }],
		...window,
	}),
	filter_multi: (window) => ({
		event_name: "api_request",
		aggregation: "p95",
		property: "duration_ms",
		interval: "auto",
		filters: [
			{ property: "env", op: "eq", value: "prod" },
			{ property: "country", op: "neq", value: COUNTRIES[0] },
			{ property: "success", op: "eq", value: true },
		],
		...window,
	}),
};

/** Every shape of every group in one map, for the mixed workload. */
export const ALL_SHAPES = { ...TIMESERIES, ...GROUP_BY, ...AGGREGATIONS, ...TABLES, ...FILTERED };
