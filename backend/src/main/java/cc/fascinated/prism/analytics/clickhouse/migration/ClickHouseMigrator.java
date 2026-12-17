package cc.fascinated.prism.analytics.clickhouse.migration;

import cc.fascinated.prism.common.security.HashUtils;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Small in-house schema migrator for ClickHouse (Flyway has no maintained ClickHouse support).
 *
 * <p>Migrations are files named {@code V<version>__<description>.sql}. Each file holds exactly one SQL statement
 * (a trailing {@code ;} is allowed), so a failed migration can never leave a half-applied file behind; ClickHouse DDL
 * is not transactional. Files are applied in version order and recorded in the {@code schema_migrations} table
 * (version, SHA-256 checksum, applied time), which this class creates itself.
 *
 * <p>Startup fails when an applied file's checksum changed, when an applied version has no file any more, or when a
 * pending file has a lower version than an applied one.
 *
 * <p>Instances starting together take turns: the runner holds a lock that is the table {@value #LOCK_TABLE}
 * ({@code CREATE TABLE} is atomic, so only one instance can create it), and the others wait for it to disappear. A
 * lock left by a crashed runner is broken once it is older than the stale limit. The DDL and the bookkeeping insert
 * cannot be one transaction, so a crash between them re-runs the statement on the next start; every migration
 * statement must therefore be idempotent ({@code IF NOT EXISTS}, or an {@code ALTER} that can repeat).
	 * The one exception the migrator absorbs itself is {@code ALTER TABLE ... REMOVE TTL}, which has no {@code IF EXISTS}
	 * form.
 */
public class ClickHouseMigrator {

	public static final String DEFAULT_LOCATION_PATTERN = "classpath:db/migration/clickhouse/V*.sql";

	private static final Logger LOGGER = LoggerFactory.getLogger(ClickHouseMigrator.class);
	private static final Pattern FILE_NAME = Pattern.compile("V(\\d+)__.+\\.sql");
	private static final Pattern REMOVE_TTL_STATEMENT = Pattern.compile("(?is)(?:\\s*--[^\\n]*)*\\s*ALTER\\s+TABLE\\s+\\S+\\s+REMOVE\\s+TTL\\s*");

	static final String LOCK_TABLE = "schema_migrations_lock";
	private static final Duration DEFAULT_LOCK_WAIT = Duration.ofMinutes(10);
	private static final Duration DEFAULT_LOCK_STALE_AFTER = Duration.ofMinutes(5);
	private static final Duration LOCK_POLL_INTERVAL = Duration.ofMillis(500);

	private final Client client;
	private final String locationPattern;
	private final Duration lockWait;
	private final Duration lockStaleAfter;

	public ClickHouseMigrator(Client client, String locationPattern) {
		this(client, locationPattern, DEFAULT_LOCK_WAIT, DEFAULT_LOCK_STALE_AFTER);
	}

	/**
	 * Creates a migrator with explicit lock timing, so tests can exercise waiting and stale locks quickly.
	 *
	 * @param client         the client to run statements on
	 * @param locationPattern Spring resource pattern of the migration files
	 * @param lockWait       how long to wait for another runner to finish before failing
	 * @param lockStaleAfter age after which a lock is considered left by a crashed runner and is broken
	 */
	ClickHouseMigrator(Client client, String locationPattern, Duration lockWait, Duration lockStaleAfter) {
		this.client = client;
		this.locationPattern = locationPattern;
		this.lockWait = lockWait;
		this.lockStaleAfter = lockStaleAfter;
	}

	/**
	 * Validates already applied migrations against the files and applies the pending ones in order.
	 *
	 * @throws IllegalStateException if validation fails or a migration cannot be applied
	 */
	public void migrate() {
		Map<Integer, Migration> migrations = loadMigrations();
		acquireLock();
		try {
			applyPending(migrations);
		} finally {
			client.execute("DROP TABLE IF EXISTS " + LOCK_TABLE).join();
		}
	}

	private void acquireLock() {
		long deadline = System.nanoTime() + lockWait.toNanos();
		while (true) {
			try {
				client.execute("CREATE TABLE " + LOCK_TABLE + " (id UInt8) ENGINE = Memory").join();
				return;
			} catch (RuntimeException exception) {
				if (!isTableAlreadyExists(exception)) {
					throw new IllegalStateException("Cannot take the ClickHouse migration lock: " + exception.getMessage(),
						exception);
				}
			}
			List<GenericRecord> locks = client.queryAll("SELECT dateDiff('second', metadata_modification_time, now()) AS age "
				+ "FROM system.tables WHERE database = currentDatabase() AND name = '" + LOCK_TABLE + "'");
			if (!locks.isEmpty() && locks.get(0).getLong("age") >= lockStaleAfter.toSeconds()) {
				LOGGER.warn("Breaking a ClickHouse migration lock older than {}", lockStaleAfter);
				client.execute("DROP TABLE IF EXISTS " + LOCK_TABLE).join();
				continue;
			}
			if (System.nanoTime() > deadline) {
				throw new IllegalStateException("Another instance holds the ClickHouse migration lock (table " + LOCK_TABLE
					+ "); waited " + lockWait);
			}
			LOGGER.info("Waiting for another instance to finish ClickHouse migrations");
			try {
				Thread.sleep(LOCK_POLL_INTERVAL.toMillis());
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("Interrupted while waiting for the ClickHouse migration lock", exception);
			}
		}
	}

	private static boolean isTableAlreadyExists(Throwable exception) {
		for (Throwable current = exception; current != null; current = current.getCause()) {
			String message = current.getMessage();
			if (message != null && (message.contains("TABLE_ALREADY_EXISTS") || message.contains("Code: 57"))) {
				return true;
			}
		}
		return false;
	}

	private void applyPending(Map<Integer, Migration> migrations) {
		client.execute("""
			CREATE TABLE IF NOT EXISTS schema_migrations
			(
				version    UInt32,
				checksum   String,
				applied_at DateTime64(3, 'UTC') DEFAULT now64(3)
			)
			ENGINE = MergeTree
			ORDER BY version
			""").join();

		Map<Integer, String> applied = new TreeMap<>();
		for (GenericRecord record : client.queryAll("SELECT version, checksum FROM schema_migrations")) {
			applied.put(record.getInteger("version"), record.getString("checksum"));
		}

		int latestApplied = 0;
		for (Map.Entry<Integer, String> entry : applied.entrySet()) {
			Migration migration = migrations.get(entry.getKey());
			if (migration == null) {
				throw new IllegalStateException("ClickHouse migration V" + entry.getKey() + " is applied but its file is missing");
			}
			if (!migration.checksum().equals(entry.getValue())) {
				throw new IllegalStateException("ClickHouse migration V" + entry.getKey() + " (" + migration.fileName()
					+ ") changed after it was applied");
			}
			latestApplied = entry.getKey();
		}

		for (Migration migration : migrations.values()) {
			if (applied.containsKey(migration.version())) {
				continue;
			}
			if (migration.version() < latestApplied) {
				throw new IllegalStateException("ClickHouse migration " + migration.fileName()
					+ " is out of order: V" + latestApplied + " is already applied");
			}
			LOGGER.info("Applying ClickHouse migration {}", migration.fileName());
			applyStatement(migration);
			// Version and checksum are an integer and a hex string, so inlining them is injection-safe.
			execute(migration, "INSERT INTO schema_migrations (version, checksum) VALUES (" + migration.version()
				+ ", '" + migration.checksum() + "')");
		}
	}

	/**
	 * Runs the migration's statement, treating a repeated {@code ALTER TABLE ... REMOVE TTL} as already applied.
	 *
	 * <p>After a crash between the DDL and the bookkeeping insert the statement runs again, and ClickHouse rejects
	 * removing a TTL that is already gone with code 36 (BAD_ARGUMENTS). The statement has no {@code IF EXISTS} form, so
	 * this one error for this one statement kind is the idempotent outcome; every other failure still aborts.
	 */
	private void applyStatement(Migration migration) {
		try {
			client.execute(migration.statement()).join();
		} catch (RuntimeException exception) {
			if (isTtlAlreadyRemoved(migration.statement(), exception)) {
				LOGGER.info("ClickHouse migration {} already applied: the table has no TTL to remove", migration.fileName());
				return;
			}
			Throwable cause = exception instanceof CompletionException && exception.getCause() != null
				? exception.getCause() : exception;
			throw new IllegalStateException("ClickHouse migration " + migration.fileName() + " failed: "
				+ cause.getMessage(), cause);
		}
	}

	private static boolean isTtlAlreadyRemoved(String statement, Throwable exception) {
		if (!REMOVE_TTL_STATEMENT.matcher(statement).matches()) {
			return false;
		}
		for (Throwable current = exception; current != null; current = current.getCause()) {
			String message = current.getMessage();
			if (message != null && message.contains("Code: 36") && message.contains("TTL")) {
				return true;
			}
		}
		return false;
	}

	private void execute(Migration migration, String sql) {
		try {
			client.execute(sql).join();
		} catch (RuntimeException exception) {
			Throwable cause = exception instanceof CompletionException && exception.getCause() != null
				? exception.getCause() : exception;
			throw new IllegalStateException("ClickHouse migration " + migration.fileName() + " failed: "
				+ cause.getMessage(), cause);
		}
	}

	private Map<Integer, Migration> loadMigrations() {
		Resource[] resources;
		try {
			resources = new PathMatchingResourcePatternResolver().getResources(locationPattern);
		} catch (IOException exception) {
			throw new UncheckedIOException("Cannot list ClickHouse migrations at " + locationPattern, exception);
		}

		Map<Integer, Migration> migrations = new TreeMap<>();
		List<Resource> sorted = new ArrayList<>(List.of(resources));
		sorted.sort(Comparator.comparing(Resource::getFilename));
		for (Resource resource : sorted) {
			String fileName = resource.getFilename();
			Matcher matcher = FILE_NAME.matcher(fileName);
			if (!matcher.matches()) {
				throw new IllegalStateException("Invalid ClickHouse migration file name: " + fileName);
			}
			int version = Integer.parseInt(matcher.group(1));
			String content;
			try {
				content = resource.getContentAsString(StandardCharsets.UTF_8);
			} catch (IOException exception) {
				throw new UncheckedIOException("Cannot read ClickHouse migration " + fileName, exception);
			}
			String statement = content.strip().replaceFirst(";$", "");
			Migration previous = migrations.put(version, new Migration(version, fileName, statement, HashUtils.sha256Hex(content)));
			if (previous != null) {
				throw new IllegalStateException("Duplicate ClickHouse migration version V" + version);
			}
		}
		return migrations;
	}

	private record Migration(int version, String fileName, String statement, String checksum) {
	}
}
