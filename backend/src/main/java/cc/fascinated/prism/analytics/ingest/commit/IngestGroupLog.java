package cc.fascinated.prism.analytics.ingest.commit;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The commit log of ingest, in Postgres. A group takes the next number and is stored with its encoded rows before
 * ClickHouse sees them, and leaves the log once ClickHouse holds them, so a crash in between loses nothing: the group is
 * still here and is written again. Numbers are handed out under one row lock that is held until the group is visible, so
 * every number below the oldest group in the log is final.
 */
@Component
public class IngestGroupLog {

	private final JdbcTemplate jdbcTemplate;
	private final TransactionTemplate transactionTemplate;

	public IngestGroupLog(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
		this.jdbcTemplate = jdbcTemplate;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
	}

	/**
	 * Stores a group under the next number.
	 *
	 * @param batches the batches of the group, whose rows are stamped with the number
	 * @return the stored group
	 */
	public StoredGroup open(List<IngestBatch> batches) {
		return transactionTemplate.execute((status) -> {
			Long id = jdbcTemplate.queryForObject("UPDATE ingest_head SET last_id = last_id + 1 RETURNING last_id", Long.class);
			int bytes = batches.stream().mapToInt(IngestBatch::bytes).sum();
			byte[] payload = new byte[bytes];
			int offset = 0;
			int rows = 0;
			for (IngestBatch batch : batches) {
				batch.encoded().stamp(id);
				System.arraycopy(batch.encoded().rows().bytes(), 0, payload, offset, batch.bytes());
				offset += batch.bytes();
				rows += batch.encoded().rows().rows();
			}
			StoredGroup group = new StoredGroup(id, batches.stream().map(IngestBatch::key).toList(),
				batches.stream().map(IngestBatch::digest).toList(), rows, payload);
			jdbcTemplate.update((connection) -> {
				PreparedStatement statement = connection.prepareStatement("INSERT INTO ingest_groups "
					+ "(id, opened_at, batch_keys, batch_digests, row_count, payload) VALUES (?, now(), ?, ?, ?, ?)");
				statement.setLong(1, id);
				statement.setArray(2, connection.createArrayOf("uuid", group.keys().stream().map(BatchKey::toUuid).toArray()));
				statement.setArray(3, connection.createArrayOf("bigint", group.digests().toArray()));
				statement.setInt(4, group.rows());
				statement.setBytes(5, payload);
				return statement;
			});
			return group;
		});
	}

	/**
	 * Removes groups whose rows ClickHouse holds, or refused as a whole.
	 *
	 * @param groups the group numbers
	 */
	public void close(List<Long> groups) {
		jdbcTemplate.update("DELETE FROM ingest_groups WHERE id = ANY (?)", (Object) groups.toArray(Long[]::new));
	}

	/**
	 * Finds the batches that are part of a group still in the log. Their outcome is not known yet, so they must not join
	 * another group.
	 *
	 * @param keys the batches to look for
	 * @return the ones in the log
	 */
	public Set<BatchKey> findOpen(Collection<BatchKey> keys) {
		Set<BatchKey> open = new HashSet<>();
		jdbcTemplate.query((connection) -> {
			Array values = connection.createArrayOf("uuid", keys.stream().map(BatchKey::toUuid).toArray());
			PreparedStatement statement = connection.prepareStatement("SELECT batch_key FROM ingest_groups, "
				+ "unnest(batch_keys) AS batch_key WHERE batch_keys && ? AND batch_key = ANY (?)");
			statement.setArray(1, values);
			statement.setArray(2, values);
			return statement;
		}, (row) -> {
			open.add(BatchKey.of(row.getObject(1, UUID.class)));
		});
		return open;
	}

	/**
	 * Lists the groups that have been in the log for a while, oldest first.
	 *
	 * @param minimumAgeSeconds how long a group must have been in the log
	 * @return the group numbers
	 */
	public List<Long> findUnfinished(long minimumAgeSeconds) {
		return jdbcTemplate.queryForList("SELECT id FROM ingest_groups WHERE opened_at <= now() - make_interval(secs => ?) "
			+ "ORDER BY id", Long.class, minimumAgeSeconds);
	}

	/**
	 * Reads a group with its rows.
	 *
	 * @param group the group number
	 * @return the group, empty when it has left the log
	 */
	public Optional<StoredGroup> find(long group) {
		return jdbcTemplate.query("SELECT batch_keys, batch_digests, row_count, payload FROM ingest_groups WHERE id = ?",
			(row, index) -> {
				List<BatchKey> keys = Arrays.stream((UUID[]) row.getArray(1).getArray()).map(BatchKey::of).toList();
				return new StoredGroup(group, keys, List.of((Long[]) row.getArray(2).getArray()), row.getInt(3),
					row.getBytes(4));
			}, group).stream().findFirst();
	}

	/**
	 * How far the log is final. Rows of an unfinished group may still be missing from {@code events}, so nothing at or
	 * after the oldest one counts yet.
	 *
	 * @return the last group before which everything is stored
	 */
	public Frontier frontier() {
		return jdbcTemplate.queryForObject("SELECT coalesce(oldest.id - 1, head.last_id), oldest.opened_at "
			+ "FROM ingest_head AS head LEFT JOIN LATERAL (SELECT id, opened_at FROM ingest_groups ORDER BY id LIMIT 1) "
			+ "AS oldest ON true", (row, index) -> {
				Timestamp openedAt = row.getTimestamp(2);
				return new Frontier(row.getLong(1), openedAt == null ? null : openedAt.toInstant());
			});
	}

	/**
	 * @return the newest group number given out, finished or not
	 */
	public long lastGroup() {
		return jdbcTemplate.queryForObject("SELECT last_id FROM ingest_head", Long.class);
	}

	/**
	 * How far the log is final.
	 *
	 * @param group the last group up to which every row is stored
	 * @param openedAt when the oldest unfinished group was opened, or {@code null} when none is unfinished
	 */
	public record Frontier(long group, Instant openedAt) {
	}

	/**
	 * A group as the log holds it.
	 *
	 * @param id the group number, which every row carries
	 * @param keys the batches of the group
	 * @param digests what each batch held, in the order of {@code keys}
	 * @param rows how many rows the payload holds
	 * @param payload the encoded rows
	 */
	public record StoredGroup(long id, List<BatchKey> keys, List<Long> digests, int rows, byte[] payload) {
	}
}
