package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.document.DocumentRows;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Merges the changed documents of a kind into a new generation of complete ones, so readers never have many changes to
 * look through. A document that did not change is copied as it is; nothing is computed from events.
 */
@Component
public class Compactor {

	private static final long LEAST_MERGED_ROWS = 5000;
	private static final long LEAST_MERGED_BYTES = 16L << 20;
	private static final String TABLE_SIZES = "SELECT table, partition, sum(rows) AS row_count, "
		+ "sum(data_uncompressed_bytes) AS byte_count FROM system.parts WHERE active AND database = currentDatabase() "
		+ "AND table IN ('actor_history', 'actor_recent') GROUP BY table, partition";
	private static final String VALUES = String.join(", ", DocumentRows.COLUMNS.subList(1, DocumentRows.COLUMNS.size()));
	private static final String COMPACT = "INSERT INTO actor_history (" + String.join(", ", DocumentRows.COLUMNS) + ") "
		+ "SELECT {target:UInt64} AS generation, " + VALUES + " FROM ("
		+ ActorPins.newest(ActorPins.PLACE, VALUES, VALUES, "", "") + " AND (notEmpty(days) OR notEmpty(session_starts) "
		+ "OR notEmpty(activity_days) OR notEmpty(entry_days) OR notEmpty(touched)))";

	private final Client client;
	private final ActorBuildProperties properties;

	/**
	 * @param client     the ClickHouse client
	 * @param properties the limits of heavy statements
	 */
	public Compactor(Client client, ActorBuildProperties properties) {
		this.client = client;
		this.properties = properties;
	}

	/**
	 * How much a generation of a table holds.
	 *
	 * @param rows  its rows
	 * @param bytes their size as a statement reads them, uncompressed
	 */
	record Size(long rows, long bytes) {

		private static final Size NOTHING = new Size(0, 0);
	}

	/**
	 * How much the tables of documents hold.
	 *
	 * @param documents the complete documents of each generation
	 * @param changed   the changed documents of each generation, every version counted
	 */
	record StoredSizes(Map<Long, Size> documents, Map<Long, Size> changed) {

		/**
		 * Whether the changed documents of a kind slow its queries down, or replaced ones that are still stored hold days
		 * retention has taken away. An actor that plays a lot has a large document, and it is the one that changes most, so
		 * few rows can hold more than all the others.
		 *
		 * @param head the kind
		 * @return whether all documents have to be written anew
		 */
		boolean isCompactionDue(KindHead head) {
			Size merged = documents.getOrDefault(head.generation(), Size.NOTHING);
			Size added = changed.getOrDefault(head.recentGeneration(), Size.NOTHING);
			boolean holdsExpired = added.rows > 0 && head.floorDay() > head.documentsFloorDay();
			return holdsExpired || added.rows > Math.max(LEAST_MERGED_ROWS, merged.rows / 2)
				|| added.bytes > Math.max(LEAST_MERGED_BYTES, merged.bytes / 2);
		}
	}

	/**
	 * @return the size of every generation
	 */
	StoredSizes storedSizes() {
		StoredSizes stored = new StoredSizes(new HashMap<>(), new HashMap<>());
		for (GenericRecord record : client.queryAll(TABLE_SIZES, Map.of(), ClickHouseQuerySettings.withoutStatistics())) {
			(record.getString("table").equals("actor_history") ? stored.documents : stored.changed)
				.put(Long.parseLong(record.getString("partition")),
					new Size(record.getLong("row_count"), record.getLong("byte_count")));
		}
		return stored;
	}

	/**
	 * Writes a generation. The changes it merges must not grow any more.
	 *
	 * @param head       the kind
	 * @param frozen     the generations of changed documents to merge
	 * @param generation the generation to write, never used before
	 */
	void run(KindHead head, List<Long> frozen, long generation) {
		Map<String, Object> parameters = head.pins().parameters(head.projectId(), head.kind());
		parameters.put("recentGenerations", frozen);
		parameters.put("target", generation);
		client.execute(COMPACT, parameters, properties.statementSettings()).join();
	}
}
