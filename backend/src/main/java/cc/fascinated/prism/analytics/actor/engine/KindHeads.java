package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.engine.KindHead.KindKey;
import cc.fascinated.prism.common.persistence.SqlArrays;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Reads and commits the heads of the actor kinds, and holds the lease of the one engine that may. A head is replaced
 * only while it is still the one that was read, the kind is not fenced and the lease is held, so a commit either names
 * exactly what was written or changes nothing.
 */
@Repository
public class KindHeads {

	private static final String LOAD = """
		SELECT kind.project_id, kind.kind, kind.epoch, kind.fenced OR project.deletion_requested_at IS NOT NULL AS fenced,
			project.type, project.retention_days,
			kind.revision - CASE WHEN kind.pending_rules IS NULL THEN 0 ELSE 1 END AS rules_revision,
			kind.pending_rules IS NOT NULL AS edit_pending, kind.build, kind.generation, kind.recent_generations,
			kind.job_generation, kind.published_revision, kind.readable_from, kind.floor_day, kind.documents_floor_day,
			kind.ingest_cursor,
			kind.receipt_until, kind.history_from, kind.voided_revisions, kind.routed_names, kind.routed_partitions
		FROM actor_kinds AS kind JOIN projects AS project ON project.id = kind.project_id""";
	private static final String STILL_CURRENT = " WHERE project_id = ? AND kind = ? AND epoch = ? "
		+ "AND published_revision = ? AND build = ? AND generation = ? AND NOT fenced "
		+ "AND EXISTS (SELECT 1 FROM actor_engine_lease WHERE owner = ?)";
	private static final String ENGINE_COLUMNS = """
		build = ?, generation = ?, recent_generations = ?, job_generation = ?, published_revision = ?, readable_from = ?,
		floor_day = ?, documents_floor_day = ?, ingest_cursor = ?, receipt_until = ?, voided_revisions = ?,
		routed_names = ?, routed_partitions = ?""";
	private static final String REPLACE = "UPDATE actor_kinds SET " + ENGINE_COLUMNS
		+ ", built_at = CASE WHEN receipt_until IS NOT DISTINCT FROM ? THEN built_at ELSE now() END" + STILL_CURRENT;
	private static final String ACTIVATE = "UPDATE actor_kinds SET " + ENGINE_COLUMNS
		+ ", built_at = now(), history_from = ?, rules = COALESCE(pending_rules, rules), "
		+ "pending_rules = NULL" + STILL_CURRENT + " AND revision = ?";

	private final JdbcTemplate jdbcTemplate;

	/**
	 * Creates the heads over the application's database.
	 *
	 * @param jdbcTemplate runs the statements
	 */
	public KindHeads(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * The rules of one kind.
	 *
	 * @param published the rules readers and ingest use, as JSON text
	 * @param pending the rules that wait for a rebuild, or {@code null}
	 * @param revision the revision of the pending rules, or of the published ones when none wait
	 * @param everPublished whether the kind was published before, by any engine
	 */
	public record StoredRules(String published, String pending, long revision, boolean everPublished) {
	}

	/**
	 * @return the head of every kind of every project
	 */
	public List<KindHead> load() {
		return jdbcTemplate.query(LOAD, KindHeads::toHead);
	}

	/**
	 * Reads the rules of a kind.
	 *
	 * @param key the kind
	 * @return the rules, or {@code null} when the kind is gone
	 */
	public StoredRules rules(KindKey key) {
		return jdbcTemplate.query("SELECT rules, pending_rules, revision, published_revision > 0 FROM actor_kinds "
				+ "WHERE project_id = ? AND kind = ?",
			(row, index) -> new StoredRules(row.getString(1), row.getString(2), row.getLong(3), row.getBoolean(4)),
			key.projectId(), key.kind()).stream().findFirst().orElse(null);
	}

	/**
	 * Replaces heads, each on its own.
	 *
	 * @param owner the engine that holds the lease
	 * @param replacements the heads read and what they become
	 * @return for each, whether it was replaced; {@code false} when it was not current any more
	 */
	public boolean[] replace(UUID owner, List<Replacement> replacements) {
		if (replacements.isEmpty()) {
			return new boolean[0];
		}
		int[] counts = jdbcTemplate.batchUpdate(REPLACE, new BatchPreparedStatementSetter() {

			@Override
			public void setValues(PreparedStatement statement, int index) throws SQLException {
				Replacement replacement = replacements.get(index);
				int position = setEngineColumns(statement, replacement.after());
				statement.setTimestamp(position++, timestamp(replacement.after().watermarkMs()));
				setGuard(statement, position, owner, replacement.before());
			}

			@Override
			public int getBatchSize() {
				return replacements.size();
			}
		});
		boolean[] replaced = new boolean[counts.length];
		for (int index = 0; index < counts.length; index++) {
			replaced[index] = counts[index] == 1;
		}
		return replaced;
	}

	/**
	 * One head to replace.
	 *
	 * @param before the head as it was read
	 * @param after what it becomes
	 */
	public record Replacement(KindHead before, KindHead after) {
	}

	/**
	 * Replaces a head by the result of a rebuild and publishes the rules it was built with.
	 *
	 * @param owner the engine that holds the lease
	 * @param replacement the head read and what it becomes
	 * @param rulesRevision the revision of the rules the rebuild used
	 * @return whether it was replaced; {@code false} when the kind or its rules changed meanwhile
	 */
	public boolean activate(UUID owner, Replacement replacement, long rulesRevision) {
		return jdbcTemplate.update(ACTIVATE, (statement) -> {
			int position = setEngineColumns(statement, replacement.after());
			statement.setTimestamp(position++, timestamp(replacement.after().historyFromMs()));
			position = setGuard(statement, position, owner, replacement.before());
			statement.setLong(position, rulesRevision);
		}) == 1;
	}

	/**
	 * A generation a rebuild or compaction is marked to write.
	 *
	 * @param kind       the kind
	 * @param generation the generation
	 * @param epoch      the epoch the kind has now
	 * @param fenced     whether the kind may not be published
	 */
	public record MarkedJob(KindKey kind, long generation, long epoch, boolean fenced) {
	}

	/**
	 * @return every generation that is marked as being written
	 */
	public List<MarkedJob> markedJobs() {
		return jdbcTemplate.query("SELECT project_id, kind, job_generation, epoch, fenced FROM actor_kinds "
			+ "WHERE job_generation IS NOT NULL", (row, index) -> new MarkedJob(new KindKey(
				row.getObject(1, UUID.class), row.getString(2)), row.getLong(3), row.getLong(4), row.getBoolean(5)));
	}

	/**
	 * Gives up on a generation that is being written, also while the kind is fenced, so its rows are never read.
	 *
	 * @param owner the engine that holds the lease
	 * @param key the kind
	 * @param generation the generation being written
	 */
	public void abandon(UUID owner, KindKey key, long generation) {
		jdbcTemplate.update("UPDATE actor_kinds SET job_generation = NULL WHERE project_id = ? AND kind = ? "
				+ "AND job_generation = ? AND EXISTS (SELECT 1 FROM actor_engine_lease WHERE owner = ?)",
			key.projectId(), key.kind(), generation, owner);
	}

	/**
	 * Tells whether a rebuild or compaction of a project may still be writing.
	 *
	 * @param projectId the project
	 * @return whether a job is marked and the backend that runs it is alive
	 */
	public boolean isJobRunning(UUID projectId) {
		return jdbcTemplate.queryForObject("SELECT EXISTS (SELECT 1 FROM actor_kinds WHERE project_id = ? "
			+ "AND job_generation IS NOT NULL) AND EXISTS (SELECT 1 FROM actor_engine_lease WHERE expires_at > now())",
			Boolean.class, projectId);
	}

	/**
	 * @return an ID no generation ever had
	 */
	public long nextGeneration() {
		return jdbcTemplate.queryForObject("SELECT nextval('actor_generation_ids')", Long.class);
	}

	/**
	 * Takes or renews the lease. An engine that stopped without releasing it is replaced once it has expired.
	 *
	 * @param owner the engine asking
	 * @param lifetime how long the lease lasts without renewal
	 * @return whether the engine holds the lease
	 */
	public boolean holdLease(UUID owner, Duration lifetime) {
		return jdbcTemplate.update("UPDATE actor_engine_lease SET owner = ?, expires_at = now() + make_interval(secs => ?) "
			+ "WHERE owner = ? OR expires_at < now()", owner, lifetime.toMillis() / 1000.0, owner) == 1;
	}

	/**
	 * Gives the lease back, so another engine takes over without waiting.
	 *
	 * @param owner the engine that holds it
	 */
	public void releaseLease(UUID owner) {
		jdbcTemplate.update("UPDATE actor_engine_lease SET owner = NULL, expires_at = '-infinity' WHERE owner = ?", owner);
	}

	private static KindHead toHead(ResultSet row, int index) throws SQLException {
		Timestamp watermark = row.getTimestamp("receipt_until");
		Timestamp historyFrom = row.getTimestamp("history_from");
		return KindHead.builder().projectId(row.getObject("project_id", UUID.class)).kind(row.getString("kind"))
			.epoch(row.getLong("epoch")).fenced(row.getBoolean("fenced")).projectType(row.getString("type"))
			.retentionDays(row.getInt("retention_days")).rulesRevision(row.getLong("rules_revision"))
			.editPending(row.getBoolean("edit_pending")).build(row.getLong("build"))
			.generation(row.getLong("generation")).recentGenerations(longs(row, "recent_generations"))
			.jobGeneration(row.getObject("job_generation", Long.class))
			.publishedRevision(row.getLong("published_revision")).readableFrom(row.getLong("readable_from"))
			.floorDay(day(row, "floor_day")).documentsFloorDay(day(row, "documents_floor_day"))
			.ingestCursor(row.getLong("ingest_cursor"))
			.watermarkMs(watermark == null ? 0 : watermark.getTime())
			.historyFromMs(historyFrom == null ? 0 : historyFrom.getTime())
			.voidedRevisions(longs(row, "voided_revisions"))
			.routedNames(RoutedNames.of(texts(row, "routed_names"), texts(row, "routed_partitions"))).build();
	}

	private static int day(ResultSet row, String column) throws SQLException {
		LocalDate day = row.getObject(column, LocalDate.class);
		return day == null ? 0 : (int) day.toEpochDay();
	}

	private static List<Long> longs(ResultSet row, String column) throws SQLException {
		return List.of((Long[]) row.getArray(column).getArray());
	}

	private static List<String> texts(ResultSet row, String column) throws SQLException {
		return List.of((String[]) row.getArray(column).getArray());
	}

	private static int setEngineColumns(PreparedStatement statement, KindHead head) throws SQLException {
		Connection connection = statement.getConnection();
		int position = 1;
		statement.setLong(position++, head.build());
		statement.setLong(position++, head.generation());
		statement.setArray(position++, connection.createArrayOf("bigint", head.recentGenerations().toArray()));
		statement.setObject(position++, head.jobGeneration(), Types.BIGINT);
		statement.setLong(position++, head.publishedRevision());
		statement.setLong(position++, head.readableFrom());
		statement.setObject(position++, head.isBuilt() ? LocalDate.ofEpochDay(head.floorDay()) : null, Types.DATE);
		statement.setObject(position++, head.isBuilt() ? LocalDate.ofEpochDay(head.documentsFloorDay()) : null, Types.DATE);
		statement.setLong(position++, head.ingestCursor());
		statement.setTimestamp(position++, timestamp(head.watermarkMs()));
		statement.setArray(position++, connection.createArrayOf("bigint", head.voidedRevisions().toArray()));
		List<Map.Entry<String, String>> routes = List.copyOf(head.routedNames().partitions().entrySet());
		statement.setArray(position++, SqlArrays.of(statement, "text", routes, Map.Entry::getKey));
		statement.setArray(position++, SqlArrays.of(statement, "text", routes, Map.Entry::getValue));
		return position;
	}

	private static int setGuard(PreparedStatement statement, int start, UUID owner, KindHead before)
		throws SQLException {
		int position = start;
		statement.setObject(position++, before.projectId());
		statement.setString(position++, before.kind());
		statement.setLong(position++, before.epoch());
		statement.setLong(position++, before.publishedRevision());
		statement.setLong(position++, before.build());
		statement.setLong(position++, before.generation());
		statement.setObject(position++, owner);
		return position;
	}

	private static Timestamp timestamp(long epochMillis) {
		return epochMillis == 0 ? null : new Timestamp(epochMillis);
	}
}
