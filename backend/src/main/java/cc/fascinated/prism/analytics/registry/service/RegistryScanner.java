package cc.fascinated.prism.analytics.registry.service;

import cc.fascinated.prism.analytics.clickhouse.ClickHouseConfiguration;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.registry.config.RegistryProperties;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Reads which event names and property keys a project's recent events used, straight from ClickHouse. Both scans
 * only look at events received after a moment and are scoped to one project. Property keys come from the JSON
 * column's own path list with the type each path was stored as.
 *
 * <p>{@code received_at} is not in the sort key, so each query also bounds {@code toDate(timestamp)}: ingest never
 * accepts a timestamp older than {@code maxTimestampAge} before the receive time, so an event received after the
 * start moment cannot have an older day than that, and ClickHouse skips the earlier granules. Within that range the
 * {@code received_at_minmax} skip index drops granules that were all received before the start moment, so a refresh
 * reads little more than the new rows. Event names are not taken from the {@code events_hourly} rollup: it is keyed
 * by event time, not receive time, so it cannot give the receive times the resume point is built from. Results are
 * read in pages ordered by key, so a project with more rows than one page is read completely.
 */
@Component
public class RegistryScanner {

	private static final String NAMES_SQL = """
		SELECT event_name, toUnixTimestamp64Milli(min(received_at)) AS first_seen,
			toUnixTimestamp64Milli(max(received_at)) AS last_seen
		FROM events
		WHERE project_id = {projectId:UUID} AND toDate(timestamp) >= toDate(fromUnixTimestamp64Milli({floor:Int64}, 'UTC'))
			AND received_at > fromUnixTimestamp64Milli({since:Int64}, 'UTC')
		GROUP BY event_name
		HAVING event_name > {afterName:String}
		ORDER BY event_name
		LIMIT {limit:UInt32}""";

	private static final String PROPERTIES_SQL = """
		SELECT event_name, tupleElement(pair, 1) AS path, arrayStringConcat(groupUniqArray(tupleElement(pair, 2)), ',') AS types,
			toUnixTimestamp64Milli(min(received_at)) AS first_seen, toUnixTimestamp64Milli(max(received_at)) AS last_seen
		FROM (
			SELECT event_name, received_at, JSONAllPathsWithTypes(properties) AS typed_paths,
				arrayJoin(arrayZip(mapKeys(typed_paths), mapValues(typed_paths))) AS pair
			FROM events
			WHERE project_id = {projectId:UUID} AND toDate(timestamp) >= toDate(fromUnixTimestamp64Milli({floor:Int64}, 'UTC'))
				AND received_at > fromUnixTimestamp64Milli({since:Int64}, 'UTC')
		)
		GROUP BY event_name, path
		HAVING (event_name, path) > ({afterName:String}, {afterPath:String})
		ORDER BY event_name, path
		LIMIT {limit:UInt32}""";

	private final Client client;
	private final RegistryProperties properties;
	private final IngestProperties ingestProperties;

	public RegistryScanner(@Qualifier(ClickHouseConfiguration.QUERY_CLIENT) Client client,
		RegistryProperties properties, IngestProperties ingestProperties) {
		this.client = client;
		this.properties = properties;
		this.ingestProperties = ingestProperties;
	}

	/**
	 * Lists the event names received after a moment, one page at a time.
	 *
	 * @param projectId the project
	 * @param since only events received after this instant count
	 * @param pageHandler called with each page: one entry per name with its first and last receive time in the range
	 */
	public void scanEventNames(UUID projectId, Instant since, Consumer<List<ScannedEvent>> pageHandler) {
		String afterName = "";
		while (true) {
			Map<String, Object> parameters = parameters(projectId, since);
			parameters.put("afterName", afterName);
			List<ScannedEvent> page = new ArrayList<>();
			for (GenericRecord row : client.queryAll(NAMES_SQL, parameters, settings())) {
				page.add(new ScannedEvent(row.getString("event_name"), Instant.ofEpochMilli(row.getLong("first_seen")),
					Instant.ofEpochMilli(row.getLong("last_seen"))));
			}
			if (page.isEmpty()) {
				return;
			}
			pageHandler.accept(page);
			if (page.size() < properties.scanPageSize()) {
				return;
			}
			afterName = page.get(page.size() - 1).eventName();
		}
	}

	/**
	 * Lists the property keys of events received after a moment, one page at a time.
	 *
	 * @param projectId the project
	 * @param since only events received after this instant count
	 * @param pageHandler called with each page: one entry per event name and key with the ClickHouse types seen
	 */
	public void scanProperties(UUID projectId, Instant since, Consumer<List<ScannedProperty>> pageHandler) {
		String afterName = "";
		String afterPath = "";
		while (true) {
			Map<String, Object> parameters = parameters(projectId, since);
			parameters.put("afterName", afterName);
			parameters.put("afterPath", afterPath);
			List<ScannedProperty> page = new ArrayList<>();
			for (GenericRecord row : client.queryAll(PROPERTIES_SQL, parameters, settings())) {
				page.add(new ScannedProperty(row.getString("event_name"), row.getString("path"),
					Arrays.asList(row.getString("types").split(",")), Instant.ofEpochMilli(row.getLong("first_seen")),
					Instant.ofEpochMilli(row.getLong("last_seen"))));
			}
			if (page.isEmpty()) {
				return;
			}
			pageHandler.accept(page);
			if (page.size() < properties.scanPageSize()) {
				return;
			}
			ScannedProperty last = page.get(page.size() - 1);
			afterName = last.eventName();
			afterPath = last.key();
		}
	}

	private Map<String, Object> parameters(UUID projectId, Instant since) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("since", since.toEpochMilli());
		parameters.put("floor", since.minus(ingestProperties.maxTimestampAge()).toEpochMilli());
		parameters.put("limit", properties.scanPageSize());
		return parameters;
	}

	private QuerySettings settings() {
		return new QuerySettings()
			.serverSetting("max_execution_time", Long.toString(Math.max(1, properties.maxExecutionTime().toSeconds())))
			.serverSetting("max_memory_usage", Long.toString(properties.maxMemoryUsage()))
			.serverSetting("max_rows_to_read", Long.toString(properties.maxRowsToRead()))
			.serverSetting("wait_end_of_query", "1");
	}

	public record ScannedEvent(String eventName, Instant firstSeen, Instant lastSeen) {
	}

	public record ScannedProperty(String eventName, String key, List<String> types, Instant firstSeen,
		Instant lastSeen) {
	}
}
