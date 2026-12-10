import { setupSession } from "../lib/auth.js";
import { orgId, param } from "../lib/config.js";
import { uuidV4 } from "../lib/data.js";
import { ACCEPTED, parse, sendJson } from "../lib/http.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";
import { HTTP_METRICS, track } from "../lib/thresholds.js";

/**
 * Org, project, API key and invite lifecycle per iteration. Members cannot be added without a second user, so the
 * member endpoints are exercised as list calls and the invite create/delete pair stands in for membership writes.
 */
const CONCURRENCY = param("BENCH_VUS", 4, 1);
const DURATION_SECONDS = param("BENCH_DURATION", 60, 10);
const OPERATIONS = [
	"org_create", "org_get", "org_members", "org_audit", "project_create", "project_get", "project_update",
	"key_create", "key_list", "key_delete", "project_members", "invite_create", "invite_list", "invite_delete",
	"project_archive", "project_delete", "org_delete", "org_list",
];

export const options = {
	scenarios: {
		orgs: { executor: "constant-vus", vus: CONCURRENCY, duration: `${DURATION_SECONDS}s`, gracefulStop: "10s" },
	},
	thresholds: track(HTTP_METRICS, OPERATIONS.map((operation) => ({ scenario: "orgs", operation }))),
	summaryTrendStats: SUMMARY_TREND_STATS,
};

export const setup = setupSession;

export default function (session) {
	const call = (method, path, body, operation) =>
		sendJson(method, path, body, session, { tags: { operation }, responseCallback: ACCEPTED });
	const suffix = uuidV4().slice(0, 8);

	call("GET", "/api/v1/orgs", undefined, "org_list");
	call("GET", `/api/v1/orgs/${orgId}`, undefined, "org_get");
	call("GET", `/api/v1/orgs/${orgId}/audit-events`, undefined, "org_audit");
	const org = parse(call("POST", "/api/v1/orgs", { name: `Bench ${suffix}`, slug: `bench-${suffix}` }, "org_create"));
	if (!org || !org.id) {
		return;
	}
	call("GET", `/api/v1/orgs/${org.id}/members`, undefined, "org_members");
	const created = parse(
		call("POST", `/api/v1/orgs/${org.id}/projects`, { name: `Project ${suffix}`, slug: `proj-${suffix}` }, "project_create"),
	);
	if (created && created.id) {
		const projectPath = `/api/v1/projects/${created.id}`;
		call("GET", projectPath, undefined, "project_get");
		call("PATCH", projectPath, { name: `Renamed ${suffix}` }, "project_update");
		const key = parse(call("POST", `${projectPath}/api-keys`, { name: "bench", kind: "SECRET" }, "key_create"));
		call("GET", `${projectPath}/api-keys`, undefined, "key_list");
		if (key && key.apiKey) {
			call("DELETE", `${projectPath}/api-keys/${key.apiKey.id}`, undefined, "key_delete");
		}
		call("GET", `${projectPath}/members`, undefined, "project_members");
		call("POST", `${projectPath}/archive`, undefined, "project_archive");
		call("DELETE", projectPath, undefined, "project_delete");
	}
	const invite = parse(
		call("POST", `/api/v1/orgs/${org.id}/invites`, { email: `bench-${suffix}@example.com`, orgRole: "MEMBER", projectGrants: [] }, "invite_create"),
	);
	call("GET", `/api/v1/orgs/${org.id}/invites`, undefined, "invite_list");
	if (invite && invite.id) {
		call("DELETE", `/api/v1/orgs/${org.id}/invites/${invite.id}`, undefined, "invite_delete");
	}
	call("DELETE", `/api/v1/orgs/${org.id}`, undefined, "org_delete");
}

export const handleSummary = writeSummary;
