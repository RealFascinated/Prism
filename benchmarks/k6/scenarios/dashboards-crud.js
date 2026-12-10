import { setupSession } from "../lib/auth.js";
import { param, project } from "../lib/config.js";
import { ACCEPTED, parse, sendJson } from "../lib/http.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";
import { HTTP_METRICS, track } from "../lib/thresholds.js";
import { uuidV4 } from "../lib/data.js";

/** One full dashboard lifecycle per iteration: create, list, read, update twice, revisions, restore, delete. */
const CONCURRENCY = param("BENCH_VUS", 4, 1);
const DURATION_SECONDS = param("BENCH_DURATION", 60, 10);
const OPERATIONS = ["create", "list", "get", "update", "revisions", "restore", "delete"];

export const options = {
	scenarios: {
		dashboards: { executor: "constant-vus", vus: CONCURRENCY, duration: `${DURATION_SECONDS}s`, gracefulStop: "10s" },
	},
	thresholds: track(HTTP_METRICS, OPERATIONS.map((operation) => ({ scenario: "dashboards", operation }))),
	summaryTrendStats: SUMMARY_TREND_STATS,
};

/** Takes a real definition from the overview endpoint, so it always matches the current schema version. */
export function setup() {
	const session = setupSession();
	const projectId = project().id;
	const definition = parse(sendJson("GET", `/api/v1/projects/${projectId}/overview-dashboard`, undefined, session));
	return { session, definition };
}

export default function ({ session, definition }) {
	const base = `/api/v1/projects/${project().id}/dashboards`;
	const call = (method, path, body, operation) =>
		sendJson(method, path, body, session, { tags: { operation }, responseCallback: ACCEPTED });

	const created = parse(call("POST", base, { name: `bench-${uuidV4()}`, definition }, "create"));
	if (!created || !created.id) {
		return;
	}
	const dashboardPath = `${base}/${created.id}`;
	call("GET", base, undefined, "list");
	call("GET", dashboardPath, undefined, "get");
	const updated = parse(call("PUT", dashboardPath, { name: created.name, definition, version: created.version }, "update"));
	call("PUT", dashboardPath, { name: created.name, definition, version: updated ? updated.version : created.version + 1 }, "update");
	call("GET", `${dashboardPath}/revisions`, undefined, "revisions");
	call("POST", `${dashboardPath}/revisions/1/restore`, undefined, "restore");
	call("DELETE", dashboardPath, undefined, "delete");
}

export const handleSummary = writeSummary;
