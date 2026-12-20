package cc.fascinated.prism.analytics.registry.service;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseConfiguration;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.registry.config.RegistryProperties;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.client.api.query.QuerySettings;
import com.clickhouse.client.api.query.Records;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Reads which event names and property keys a project's recent events used, straight from ClickHouse. Both scans
 * only look at events received in a fixed interval and are scoped to one project. Property keys come from the JSON
 * column's own path list with the type each path was stored as.
 *
 * <p>{@code received_at} is not in the sort key, so each query also bounds {@code toDate(timestamp)}: ingest never
 * accepts a timestamp older than {@code maxTimestampAge} before the receive time, so an event received after the
 * start moment cannot have an older day than that, and ClickHouse skips the earlier granules. Within that range the
 * {@code received_at_minmax} skip index drops granules that were all received before the start moment, so a refresh
 * reads little more than the new rows. Event names are not taken from the {@code events_hourly} rollup: it is keyed
 * by event time, not receive time, so it cannot give the receive times the resume point is built from. Results are
 * streamed in key order and consumed in bounded pages.
 */
@Component
public class RegistryScanner {

	private static final String NAMES_SQL = """
		SELECT event_name, toUnixTimestamp64Milli(min(received_at)) AS first_seen,
			toUnixTimestamp64Milli(max(received_at)) AS last_seen
		FROM events
		WHERE project_id = {projectId:UUID} AND toDate(timestamp) >= toDate(fromUnixTimestamp64Milli({floor:Int64}, 'UTC'))
			AND received_at > fromUnixTimestamp64Milli({since:Int64}, 'UTC')
				AND received_at <= fromUnixTimestamp64Milli({through:Int64}, 'UTC')
		GROUP BY event_name
		HAVING event_name != ''
		ORDER BY event_name""";

	private static final String PROPERTIES_SQL = """
		SELECT event_name, tupleElement(pair, 1) AS path, arrayStringConcat(groupUniqArray(tupleElement(pair, 2)), ',') AS types,
			toUnixTimestamp64Milli(min(received_at)) AS first_seen, toUnixTimestamp64Milli(max(received_at)) AS last_seen
		FROM (
			SELECT event_name, received_at, JSONAllPathsWithTypes(properties) AS typed_paths,
				arrayJoin(arrayZip(mapKeys(typed_paths), mapValues(typed_paths))) AS pair
			FROM events
			WHERE project_id = {projectId:UUID} AND toDate(timestamp) >= toDate(fromUnixTimestamp64Milli({floor:Int64}, 'UTC'))
				AND received_at > fromUnixTimestamp64Milli({since:Int64}, 'UTC')
				AND received_at <= fromUnixTimestamp64Milli({through:Int64}, 'UTC')
		)
		GROUP BY event_name, path
		HAVING (event_name, path) > ('', '')
		ORDER BY event_name, path""";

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
	 * @param through only events received at or before this instant count
	 * @param pageHandler called with each page: one entry per name with its first and last receive time in the range
	 */
	public void scanEventNames(UUID projectId, Instant since, Instant through, Consumer<List<ScannedEvent>> pageHandler) {
		scanPages(NAMES_SQL, projectId, since, through, this::toScannedEvent, pageHandler);
	}

	/**
	 * Lists the property keys of events received after a moment, one page at a time.
	 *
	 * @param projectId the project
	 * @param since only events received after this instant count
	 * @param through only events received at or before this instant count
	 * @param pageHandler called with each page: one entry per event name and key with the ClickHouse types seen
	 */
	public void scanProperties(UUID projectId, Instant since, Instant through,
		Consumer<List<ScannedProperty>> pageHandler) {
		scanPages(PROPERTIES_SQL, projectId, since, through, this::toScannedProperty, pageHandler);
	}

	private <T> void scanPages(String sql, UUID projectId, Instant since, Instant through,
		Function<GenericRecord, T> rowMapper, Consumer<List<T>> pageHandler) {
		Map<String, Object> parameters = Map.of("projectId", projectId.toString(), "since", since.toEpochMilli(),
			"through", through.toEpochMilli(), "floor", since.minus(ingestProperties.maxTimestampAge()).toEpochMilli());
		Records records = client.queryRecords(sql, parameters, settings()).join();
		try {
			List<T> page = new ArrayList<>(properties.scanPageSize());
			for (GenericRecord row : records) {
				page.add(rowMapper.apply(row));
				if (page.size() == properties.scanPageSize()) {
					pageHandler.accept(page);
					page = new ArrayList<>(properties.scanPageSize());
				}
			}
			if (!page.isEmpty()) {
				pageHandler.accept(page);
			}
		} finally {
			try {
				records.close();
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("Registry scan was interrupted", exception);
			} catch (Exception exception) {
				throw new IllegalStateException("Registry scan could not be closed", exception);
			}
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

	private QuerySettings settings() {
		return ClickHouseQuerySettings.withoutStatistics(ClickHouseQuerySettings.guardrails(properties.maxExecutionTime(),
			properties.maxMemoryUsage(), properties.maxRowsToRead()));
	}

	public record ScannedEvent(String eventName, Instant firstSeen, Instant lastSeen) {
	}

	public record ScannedProperty(String eventName, String key, List<String> types, Instant firstSeen,
		Instant lastSeen) {
	}
}
