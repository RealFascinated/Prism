import { clickhouse, queryTotal } from "./clickhouse.ts";
import {
	CHUNK_ROWS, COUNTRIES, ENVIRONMENTS, EVENT_NAMES, PLATFORMS, REGIONS, SPAN_DAYS,
} from "./config.ts";
import {
	COUNT_PROJECT_EVENTS, DELETE_PROJECT_EVENTS, DELETE_PROJECT_ROLLUP, INSERT_SYNTHETIC_EVENTS, SUM_PROJECT_ROLLUP,
} from "./sql.ts";

/**
 * Inserts synthetic events chunk by chunk. The events_hourly materialized view fires on every inserted block, so the
 * rollup is filled by the same path as real ingest.
 *
 * @returns the load time in seconds
 */
export async function loadEvents(projectId: string, retentionDays: number, totalRows: number): Promise<number> {
	const salt = Math.floor(Math.random() * 1_000_000_000);
	const started = performance.now();
	for (let offset = 0; offset < totalRows; offset += CHUNK_ROWS) {
		await clickhouse.command({
			query: INSERT_SYNTHETIC_EVENTS,
			query_params: {
				projectId,
				retentionDays,
				salt,
				offset,
				count: Math.min(CHUNK_ROWS, totalRows - offset),
				spanDays: SPAN_DAYS,
				actorCount: Math.max(1000, Math.floor(totalRows / 10)),
				accountCount: Math.max(5000, Math.floor(totalRows / 5)),
				eventNames: EVENT_NAMES,
				environments: ENVIRONMENTS,
				regions: REGIONS,
				platforms: PLATFORMS,
				countries: COUNTRIES,
			},
			clickhouse_settings: {
				max_insert_threads: "8",
				min_insert_block_size_rows: "1000000",
				output_format_json_skip_null_value_in_named_tuples: 1,
			},
		});
		const loaded = Math.min(offset + CHUNK_ROWS, totalRows);
		console.log(`  ${loaded}/${totalRows} rows (${((performance.now() - started) / 1000).toFixed(1)}s)`);
	}
	return (performance.now() - started) / 1000;
}

/** Deletes a project's events and rollup rows and waits for the mutations to finish. */
export async function resetProject(projectId: string): Promise<void> {
	for (const query of [DELETE_PROJECT_EVENTS, DELETE_PROJECT_ROLLUP]) {
		await clickhouse.command({ query, query_params: { projectId }, clickhouse_settings: { mutations_sync: "2" } });
	}
}

/** Raw rows and rollup rows counted for a project; the rollup total must equal the raw count. */
export async function countRows(projectId: string): Promise<{ events: number; rollup: number }> {
	return {
		events: await queryTotal(COUNT_PROJECT_EVENTS, projectId),
		rollup: await queryTotal(SUM_PROJECT_ROLLUP, projectId),
	};
}
