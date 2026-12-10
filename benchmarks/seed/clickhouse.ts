import { createClient } from "@clickhouse/client";
import { CLICKHOUSE } from "./config.ts";

export const clickhouse = createClient({
	url: CLICKHOUSE.url,
	username: CLICKHOUSE.username,
	password: CLICKHOUSE.password,
	database: CLICKHOUSE.database,
	request_timeout: 30 * 60 * 1000,
	clickhouse_settings: { send_progress_in_http_headers: 1, http_headers_progress_interval_ms: "60000" },
});

/** Runs a single-value `SELECT ... AS total` query. */
export async function queryTotal(query: string, projectId: string): Promise<number> {
	const result = await clickhouse.query({ query, query_params: { projectId }, format: "JSONEachRow" });
	const [row] = await result.json<{ total: string | number }>();
	return Number(row.total);
}
