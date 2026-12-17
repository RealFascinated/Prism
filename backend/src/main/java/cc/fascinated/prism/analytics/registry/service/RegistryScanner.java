package cc.fascinated.prism.analytics.registry.service;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseConfiguration;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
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
import java.util.function.Function;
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
		scanPages(NAMES_SQL, projectId, since, Map.of("afterName", ""), this::toScannedEvent,
			event -> Map.of("afterName", event.eventName()), pageHandler);
	}

	/**
	 * Lists the property keys of events received after a moment, one page at a time.
	 *
	 * @param projectId the project
	 * @param since only events received after this instant count
	 * @param pageHandler called with each page: one entry per event name and key with the ClickHouse types seen
	 */
	public void scanProperties(UUID projectId, Instant since, Consumer<List<ScannedProperty>> pageHandler) {
		scanPages(PROPERTIES_SQL, projectId, since, Map.of("afterName", "", "afterPath", ""), this::toScannedProperty,
			property -> Map.of("afterName", property.eventName(), "afterPath", property.key()), pageHandler);
	}

	/**
	 * Reads a keyset-paged scan to its end: each page starts after the last row of the previous one, and the scan
	 * stops at the first empty page or the first page shorter than the page size.
	 *
	 * @param sql            the scan statement, which takes the cursor as parameters
	 * @param projectId      the project
	 * @param since          only events received after this instant count
	 * @param startCursor    the cursor parameters for the first page
	 * @param rowMapper      turns one ClickHouse row into a scanned entry
	 * @param cursorOf       the cursor parameters that start the page after this entry
	 * @param pageHandler    called with each non-empty page
	 * @param <T>            the scanned entry type
	 */
	private <T> void scanPages(String sql, UUID projectId, Instant since, Map<String, Object> startCursor,
		Function<GenericRecord, T> rowMapper, Function<T, Map<String, Object>> cursorOf, Consumer<List<T>> pageHandler) {
		Map<String, Object> cursor = startCursor;
		while (true) {
			Map<String, Object> parameters = parameters(projectId, since);
			parameters.putAll(cursor);
			List<T> page = new ArrayList<>();
			for (GenericRecord row : client.queryAll(sql, parameters, settings())) {
				page.add(rowMapper.apply(row));
			}
			if (page.isEmpty()) {
				return;
			}
			pageHandler.accept(page);
			if (page.size() < properties.scanPageSize()) {
				return;
			}
			cursor = cursorOf.apply(page.get(page.size() - 1));
		}
	}

	private ScannedEvent toScannedEvent(GenericRecord row) {
		return new ScannedEvent(row.getString("event_name"), Instant.ofEpochMilli(row.getLong("first_seen")),
			Instant.ofEpochMilli(row.getLong("last_seen")));
	}

	private ScannedProperty toScannedProperty(GenericRecord row) {
		return new ScannedProperty(row.getString("event_name"), row.getString("path"),
			Arrays.asList(row.getString("types").split(",")), Instant.ofEpochMilli(row.getLong("first_seen")),
			Instant.ofEpochMilli(row.getLong("last_seen")));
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
		return ClickHouseQuerySettings.guardrails(properties.maxExecutionTime(), properties.maxMemoryUsage(),
			properties.maxRowsToRead());
	}

	public record ScannedEvent(String eventName, Instant firstSeen, Instant lastSeen) {
	}

	public record ScannedProperty(String eventName, String key, List<String> types, Instant firstSeen,
		Instant lastSeen) {
	}
}
