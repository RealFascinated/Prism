package cc.fascinated.prism.analytics.clickhouse.migration;

import cc.fascinated.prism.common.security.HashUtils;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.command.CommandSettings;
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
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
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
 * <p>Instances starting together take turns with a lease held in the table {@value #LOCK_TABLE}. Creating the table is
 * atomic, so only one runner can hold it, and the row it is created with names the owner and when the lease expires.
 * The owner renews the lease from a heartbeat for as long as it runs, so a live runner is never taken over however long
 * its migrations take. Another runner takes the lock over only once the lease has expired, and a runner releases or
 * renews only the lock it owns. The DDL and the bookkeeping insert cannot be one transaction, so a crash between them
 * re-runs the statement on the next start; every migration statement must therefore be idempotent ({@code IF NOT
 * EXISTS}, or an {@code ALTER} that can repeat).
 *
 * <p>The one exception the migrator absorbs itself is {@code ALTER TABLE ... REMOVE TTL}, which has no {@code IF EXISTS}
 * form.
 */
public class ClickHouseMigrator {

	public static final String DEFAULT_LOCATION_PATTERN = "classpath:db/migration/clickhouse/V*.sql";

	private static final Logger LOGGER = LoggerFactory.getLogger(ClickHouseMigrator.class);
	private static final Pattern FILE_NAME = Pattern.compile("V(\\d+)__.+\\.sql");
	private static final Pattern REMOVE_TTL_STATEMENT = Pattern.compile("(?is)(?:\\s*--[^\\n]*)*\\s*ALTER\\s+TABLE\\s+\\S+\\s+REMOVE\\s+TTL\\s*");

	static final String LOCK_TABLE = "schema_migrations_lock";
	private static final String LEASE_COLUMN = "lease_expires_at";
	private static final Duration DEFAULT_LOCK_WAIT = Duration.ofMinutes(10);
	private static final Duration DEFAULT_LEASE = Duration.ofSeconds(30);
	private static final Duration LOCK_POLL_INTERVAL = Duration.ofMillis(500);
	/** A statement that moves data, such as a backfill, stays silent for as long as it reads; the lease heartbeat keeps the lock meanwhile. */
	private static final Duration STATEMENT_TIMEOUT = Duration.ofHours(2);

	private final Client client;
	private final String locationPattern;
	private final Duration lockWait;
	private final Duration lease;

	public ClickHouseMigrator(Client client, String locationPattern) {
		this(client, locationPattern, DEFAULT_LOCK_WAIT, DEFAULT_LEASE);
	}

	/**
	 * Creates a migrator with explicit lock timing, so tests can exercise waiting and expired leases quickly.
	 *
	 * @param client         the client to run statements on
	 * @param locationPattern Spring resource pattern of the migration files
	 * @param lockWait       how long to wait for another runner to finish before failing
	 * @param lease          how long a lock stays held without renewal before another runner may take it over; the owner
	 *                       renews it every third of this duration
	 */
	ClickHouseMigrator(Client client, String locationPattern, Duration lockWait, Duration lease) {
		this.client = client;
		this.locationPattern = locationPattern;
		this.lockWait = lockWait;
		this.lease = lease;
	}

	/**
	 * Validates already applied migrations against the files and applies the pending ones in order.
	 *
	 * @throws IllegalStateException if validation fails or a migration cannot be applied
	 */
	public void migrate() {
		Map<Integer, Migration> migrations = loadMigrations();
		String owner = UUID.randomUUID().toString();
		acquireLock(owner);
		ScheduledExecutorService heartbeat = startHeartbeat(owner);
		try {
			applyPending(migrations);
		} finally {
			heartbeat.shutdownNow();
			releaseLock(owner);
		}
	}

	private void acquireLock(String owner) {
		long deadline = System.nanoTime() + lockWait.toNanos();
		while (true) {
			if (tryCreateLock(owner)) {
				return;
			}
			LockState holder = readLock(LOCK_TABLE);
			if (holder != null && holder.expired()) {
				LOGGER.warn("Taking over a ClickHouse migration lock whose lease has expired");
				removeLock(LockState::expired);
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

	/**
	 * Takes the lock by creating its table with the owner's first lease row, so a lock never exists without an owner.
	 *
	 * @param owner the random id of this run
	 * @return {@code true} when the lock is now held by this run, {@code false} when another run holds it
	 */
	private boolean tryCreateLock(String owner) {
		try {
			client.execute("CREATE TABLE " + LOCK_TABLE + " ENGINE = Memory AS SELECT '" + owner + "' AS owner, "
				+ leaseExpression() + " AS " + LEASE_COLUMN).join();
			return true;
		} catch (RuntimeException exception) {
			if (!isTableAlreadyExists(exception)) {
				throw new IllegalStateException("Cannot take the ClickHouse migration lock: " + exception.getMessage(),
					exception);
			}
			return false;
		}
	}

	/**
	 * Starts the lease heartbeat for a held lock.
	 *
	 * @param owner the random id of this run
	 * @return the executor running the heartbeat; the caller shuts it down when the lock is released
	 */
	private ScheduledExecutorService startHeartbeat(String owner) {
		ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor((runnable) -> {
			Thread thread = new Thread(runnable, "clickhouse-migration-lease");
			thread.setDaemon(true);
			return thread;
		});
		long intervalMillis = Math.max(1, lease.toMillis() / 3);
		heartbeat.scheduleAtFixedRate(() -> {
			try {
				renewLease(owner);
			} catch (RuntimeException exception) {
				LOGGER.warn("Cannot renew the ClickHouse migration lease; it may expire", exception);
			}
		}, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
		return heartbeat;
	}

	/**
	 * Extends the lease of the lock this run holds. Does nothing when the lock now belongs to another run.
	 *
	 * @param owner the random id of this run
	 */
	private void renewLease(String owner) {
		LockState holder = readLock(LOCK_TABLE);
		if (holder == null || !owner.equals(holder.owner())) {
			LOGGER.warn("The ClickHouse migration lock is no longer held by this run; not renewing it");
			return;
		}
		client.execute("INSERT INTO " + LOCK_TABLE + " SELECT '" + owner + "', " + leaseExpression()).join();
	}

	/**
	 * Releases the lock when this run holds it. A lock another run has taken over is left in place.
	 *
	 * @param owner the random id of this run
	 */
	private void releaseLock(String owner) {
		if (!removeLock((holder) -> owner.equals(holder.owner()))) {
			LOGGER.warn("The ClickHouse migration lock was not held by this run when it finished");
		}
	}

	/**
	 * Removes the lock table only when the table being removed satisfies the predicate. The table is first renamed away,
	 * so the check and the drop apply to the same object and a concurrent takeover cannot be dropped by mistake. A table
	 * that fails the predicate is renamed back.
	 *
	 * @param removable decides from the lock's state whether it may be removed
	 * @return {@code true} when the lock was removed, {@code false} when there was no lock or it did not qualify
	 * @throws IllegalStateException if a lock that did not qualify cannot be restored because another lock took its name
	 */
	private boolean removeLock(Predicate<LockState> removable) {
		if (readLock(LOCK_TABLE) == null) {
			return false;
		}
		String parked = LOCK_TABLE + "_parked_" + UUID.randomUUID().toString().replace("-", "");
		try {
			client.execute("RENAME TABLE " + LOCK_TABLE + " TO " + parked).join();
		} catch (RuntimeException exception) {
			if (isUnknownTable(exception)) {
				return false;
			}
			throw new IllegalStateException("Cannot move the ClickHouse migration lock aside: " + exception.getMessage(),
				exception);
		}
		LockState parkedState = readLock(parked);
		if (parkedState != null && removable.test(parkedState)) {
			client.execute("DROP TABLE IF EXISTS " + parked).join();
			return true;
		}
		try {
			client.execute("RENAME TABLE " + parked + " TO " + LOCK_TABLE).join();
		} catch (RuntimeException exception) {
			throw new IllegalStateException("Lost the ClickHouse migration lock to a concurrent takeover; "
				+ "retry the migration", exception);
		}
		return false;
	}

	/**
	 * Reads the owner and expiry of a lock table, judged by ClickHouse's clock. A lock without the lease column comes from
	 * an earlier migrator that had no leases, so it is reported as expired; a lock table without rows reports as expired
	 * too, since no run is renewing it.
	 *
	 * @param table the lock table to read
	 * @return the lock's state, or {@code null} when the table does not exist
	 */
	private LockState readLock(String table) {
		GenericRecord shape = client.queryAll("SELECT count() AS column_count, countIf(name = '" + LEASE_COLUMN
			+ "') AS leased FROM system.columns WHERE database = currentDatabase() AND table = '" + table + "'").getFirst();
		if (shape.getLong("column_count") == 0) {
			return null;
		}
		if (shape.getLong("leased") == 0) {
			return new LockState("", true);
		}
		List<GenericRecord> holders;
		try {
			holders = client.queryAll("SELECT owner, toUInt32(" + LEASE_COLUMN + " < now64(3, 'UTC')) "
				+ "AS expired FROM " + table + " ORDER BY " + LEASE_COLUMN + " DESC LIMIT 1");
		} catch (RuntimeException exception) {
			// The owner released the lock between the check above and this read, so the table is gone and nothing holds it.
			if (isUnknownTable(exception)) {
				return null;
			}
			throw exception;
		}
		if (holders.isEmpty()) {
			return new LockState("", true);
		}
		GenericRecord holder = holders.getFirst();
		return new LockState(holder.getString("owner"), holder.getInteger("expired") == 1);
	}

	/**
	 * The lease expiry for a row written now, in ClickHouse's clock so every runner measures the lease the same way.
	 *
	 * @return the SQL expression for the expiry
	 */
	private String leaseExpression() {
		return "now64(3, 'UTC') + toIntervalMillisecond(" + lease.toMillis() + ")";
	}

	private static boolean isTableAlreadyExists(Throwable exception) {
		return hasErrorCode(exception, "TABLE_ALREADY_EXISTS", "Code: 57");
	}

	private static boolean isUnknownTable(Throwable exception) {
		return hasErrorCode(exception, "UNKNOWN_TABLE", "Code: 60");
	}

	private static boolean hasErrorCode(Throwable exception, String name, String code) {
		for (Throwable current = exception; current != null; current = current.getCause()) {
			String message = current.getMessage();
			if (message != null && (message.contains(name) || message.contains(code))) {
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
			CommandSettings settings = new CommandSettings();
			settings.setOption("socket_timeout", STATEMENT_TIMEOUT.toMillis());
			settings.serverSetting("max_execution_time", String.valueOf(STATEMENT_TIMEOUT.toSeconds()));
			client.execute(migration.statement(), Map.of(), settings).join();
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

	/**
	 * The owner and lease state of a lock table.
	 *
	 * @param owner the random id of the run holding the lock, empty when the lock has no owner
	 * @param expired whether the lease has run out
	 */
	private record LockState(String owner, boolean expired) {
	}

	private record Migration(int version, String fileName, String statement, String checksum) {
	}
}
