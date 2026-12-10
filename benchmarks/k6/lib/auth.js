import http from "k6/http";
import { admin, apiUrl } from "./config.js";
import { sendJson } from "./http.js";

/** Reads the cookie value a response set, or undefined. */
function cookieValue(response, name) {
	const cookies = response.cookies[name];
	return cookies && cookies.length > 0 ? cookies[0].value : undefined;
}

/**
 * Signs in with its own cookie jar and returns the headers that authenticate later requests. The server wants the
 * XSRF cookie echoed as a header on every write, so one call to a public endpoint comes first to receive it.
 */
export function login(params = {}) {
	const jar = new http.CookieJar();
	const bootstrap = http.get(`${apiUrl}/api/v1/setup/status`, { jar });
	const xsrfToken = cookieValue(bootstrap, "XSRF-TOKEN");
	const response = sendJson(
		"POST",
		"/api/v1/auth/login",
		{ email: admin.email, password: admin.password },
		{ "X-XSRF-TOKEN": xsrfToken },
		{ ...params, jar },
	);
	return { response, jar, xsrfToken };
}

/** Headers for a session established by {@link login}, usable by every VU since the session is not per VU. */
export function sessionHeaders(session) {
	const sessionCookie = cookieValue(session.response, "SESSION");
	const xsrfToken = cookieValue(session.response, "XSRF-TOKEN") || session.xsrfToken;
	return {
		Cookie: `SESSION=${sessionCookie}; XSRF-TOKEN=${xsrfToken}`,
		"X-XSRF-TOKEN": xsrfToken,
	};
}

/** For `setup()`: one login whose headers every VU shares. Fails the run when the login does not succeed. */
export function setupSession() {
	const session = login();
	if (session.response.status !== 200) {
		throw new Error(`login failed with status ${session.response.status}`);
	}
	return sessionHeaders(session);
}

/** Bearer header for an ingest API key. */
export function keyHeaders(apiKey, origin) {
	const headers = { Authorization: `Bearer ${apiKey}` };
	if (origin) {
		headers.Origin = origin;
	}
	return headers;
}
