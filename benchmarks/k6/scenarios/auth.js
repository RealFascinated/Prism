import http from "k6/http";
import { Counter } from "k6/metrics";
import { login, setupSession } from "../lib/auth.js";
import { apiUrl, param } from "../lib/config.js";
import { sendJson } from "../lib/http.js";
import { SUMMARY_TREND_STATS, writeSummary } from "../lib/summary.js";
import { HTTP_METRICS, track } from "../lib/thresholds.js";

/**
 * Three phases run one after the other: logins (bound by Argon2 hashing, so a busy server answers 503 and those are
 * counted in `auth_server_busy` instead of as failures), `/auth/me` session lookups at a fixed rate, and
 * login-then-logout cycles.
 */
const LOGIN_VUS = param("BENCH_VUS", 16, 4);
const ME_RATE = param("BENCH_RATE", 1000, 50);
const PHASE_SECONDS = param("BENCH_DURATION", 30, 5);

const serverBusy = new Counter("auth_server_busy");
const BUSY_OK = http.expectedStatuses(200, 503);

export const options = {
	scenarios: {
		login: { executor: "constant-vus", exec: "loginOnly", vus: LOGIN_VUS, duration: `${PHASE_SECONDS}s`, gracefulStop: "10s" },
		me: {
			executor: "constant-arrival-rate",
			exec: "sessionLookup",
			rate: ME_RATE,
			timeUnit: "1s",
			duration: `${PHASE_SECONDS}s`,
			startTime: `${PHASE_SECONDS + 10}s`,
			preAllocatedVUs: 50,
			maxVUs: 500,
			gracefulStop: "10s",
		},
		logout: {
			executor: "constant-vus",
			exec: "loginLogout",
			vus: LOGIN_VUS,
			duration: `${PHASE_SECONDS}s`,
			startTime: `${2 * (PHASE_SECONDS + 10)}s`,
			gracefulStop: "10s",
		},
	},
	thresholds: track([...HTTP_METRICS, "auth_server_busy"], [
		{ scenario: "login" },
		{ scenario: "me" },
		{ scenario: "logout", operation: "login" },
		{ scenario: "logout", operation: "logout" },
	]),
	summaryTrendStats: SUMMARY_TREND_STATS,
};

export const setup = setupSession;

function attemptLogin(operation) {
	const session = login({ tags: { operation }, responseCallback: BUSY_OK });
	if (session.response.status === 503) {
		serverBusy.add(1);
	}
	return session;
}

export function loginOnly() {
	attemptLogin("login");
}

export function sessionLookup(session) {
	sendJson("GET", "/api/v1/auth/me", undefined, session, { tags: { operation: "me" } });
}

export function loginLogout() {
	const session = attemptLogin("login");
	if (session.response.status !== 200) {
		return;
	}
	const xsrfToken = session.jar.cookiesForURL(apiUrl)["XSRF-TOKEN"][0];
	http.post(`${apiUrl}/api/v1/auth/logout`, null, {
		jar: session.jar,
		headers: { "X-XSRF-TOKEN": xsrfToken },
		tags: { operation: "logout" },
		responseCallback: http.expectedStatuses(204),
	});
}

export const handleSummary = writeSummary;
export default loginOnly;
