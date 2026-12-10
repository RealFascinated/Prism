import http from "k6/http";
import { apiUrl } from "./config.js";

/** Only 200 counts as success; scenarios that expect other statuses pass their own callback. */
http.setResponseCallback(http.expectedStatuses(200));

export const ACCEPTED = http.expectedStatuses(200, 201, 202, 204);

/** Sends JSON with the given headers. `params` is passed to k6 as is (tags, responseCallback, jar). */
export function sendJson(method, path, body, headers = {}, params = {}) {
	const payload = body === undefined ? null : JSON.stringify(body);
	return http.request(method, `${apiUrl}${path}`, payload, {
		...params,
		headers: { Accept: "application/json", "Content-Type": "application/json", ...headers },
	});
}

/** The parsed body of a response, or undefined when it is empty or not JSON. */
export function parse(response) {
	try {
		return response.json();
	} catch {
		return undefined;
	}
}
