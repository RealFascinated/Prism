package cc.fascinated.prism.analytics.clickhouse.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import cc.fascinated.prism.support.ClickHouseTestDatabase;
import cc.fascinated.prism.support.SharedClickHouse;
import com.clickhouse.client.api.Client;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

class ClickHouseMigratorTests {

	private static final int BUNDLED_MIGRATION_COUNT = bundledMigrationCount();
	private ClickHouseTestDatabase database;
	private Client client;

	@BeforeEach
	void freshDatabase() {
		database = ClickHouseTestDatabase.empty(SharedClickHouse.plain());
		client = database.client();
	}

	@AfterEach
	void dropDatabase() {
		database.close();
	}

	private ClickHouseMigrator bundledMigrator() {
		return new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN);
	}

	private long count(String sql) {
		return client.queryAll(sql).get(0).getLong(1);
	}

	@Test
	void firstAndLastSeenBackfillKeepsEveryRollupRowWhileEventsAreInserted(@TempDir Path directory) throws Exception {
		int lastVersionBeforeFirstLast = 60;
		for (Resource resource : new PathMatchingResourcePatternResolver().getResources(ClickHouseMigrator.DEFAULT_LOCATION_PATTERN)) {
			String name = resource.getFilename();
			if (Integer.parseInt(name.substring(1, name.indexOf("__"))) <= lastVersionBeforeFirstLast) {
				Files.write(directory.resolve(name), resource.getContentAsByteArray());
			}
		}
		new ClickHouseMigrator(client, "file:" + directory + "/V*.sql").migrate();
		long hourStart = System.currentTimeMillis() / 3_600_000L * 3_600_000L - 3_600_000L;
		for (int index = 0; index < 200; index++) {
			insertEvent(hourStart + index * 1_000L);
		}
		AtomicBoolean running = new AtomicBoolean(true);
		AtomicInteger inserted = new AtomicInteger();
		ExecutorService writer = Executors.newSingleThreadExecutor();
		Future<?> inserts = writer.submit(() -> {
			while (running.get()) {
				insertEvent(hourStart + 300_000L + inserted.getAndIncrement());
			}
		});
		try {
			bundledMigrator().migrate();
		} finally {
			running.set(false);
			inserts.get(30, TimeUnit.SECONDS);
			writer.shutdownNow();
		}
		bundledMigrator().migrate();

		long total = 200 + inserted.get();
		assertSoftly((softly) -> {
			softly.assertThat(count("SELECT count() FROM events")).isEqualTo(total);
			softly.assertThat(count("SELECT sum(event_count) FROM events_hourly")).isEqualTo(total);
			softly.assertThat(count("SELECT toUnixTimestamp64Milli(min(first_at)) FROM events_hourly")).isEqualTo(hourStart);
			softly.assertThat(count("SELECT toUnixTimestamp64Milli(max(last_at)) FROM events_hourly"))
				.isEqualTo(count("SELECT toUnixTimestamp64Milli(max(timestamp)) FROM events"));
		});
	}

	private void insertEvent(long timestampMillis) {
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, retention_days) "
			+ SharedClickHouse.SYNCHRONOUS_INSERT + "VALUES ('00000000-0000-0000-0000-000000000001', 'web', "
			+ "'purchase', 'actor', fromUnixTimestamp64Milli(" + timestampMillis + "), 30)").join();
	}

	@Test
	void appliesAllMigrationsAndIsIdempotent() {
		bundledMigrator().migrate();
		bundledMigrator().migrate();

		assertThat(count("SELECT count() FROM schema_migrations")).isEqualTo(BUNDLED_MIGRATION_COUNT);
	}

	@Test
	void rejectsChangedChecksumOfAppliedMigration(@TempDir Path directory) throws Exception {
		Path migration = directory.resolve("V1__sample.sql");
		Files.writeString(migration, "CREATE TABLE events (id UInt8) ENGINE = MergeTree ORDER BY id;");
		String pattern = "file:" + directory + "/V*.sql";
		new ClickHouseMigrator(client, pattern).migrate();

		Files.writeString(migration, "CREATE TABLE events (id UInt16) ENGINE = MergeTree ORDER BY id;");

		assertThatThrownBy(() -> new ClickHouseMigrator(client, pattern).migrate())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("V1")
			.hasMessageContaining("changed");
	}

	@Test
	void rejectsOutOfOrderAndMissingVersions(@TempDir Path directory) throws Exception {
		String pattern = "file:" + directory + "/V*.sql";
		Files.writeString(directory.resolve("V2__second.sql"), "CREATE TABLE events (id UInt8) ENGINE = MergeTree ORDER BY id");
		new ClickHouseMigrator(client, pattern).migrate();

		Files.writeString(directory.resolve("V1__first.sql"), "CREATE TABLE events_hourly (id UInt8) ENGINE = MergeTree ORDER BY id");
		assertThatThrownBy(() -> new ClickHouseMigrator(client, pattern).migrate())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("out of order");

		Files.delete(directory.resolve("V1__first.sql"));
		Files.delete(directory.resolve("V2__second.sql"));
		Files.writeString(directory.resolve("V3__third.sql"), "SELECT 1");
		assertThatThrownBy(() -> new ClickHouseMigrator(client, pattern).migrate())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("file is missing");
	}

	@Test
	void recoversWhenACrashLeftDdlWithoutBookkeeping() throws Exception {
		bundledMigrator().migrate();
		client.execute("DELETE FROM schema_migrations WHERE version >= 2").join();

		bundledMigrator().migrate();

		assertThat(count("SELECT count() FROM schema_migrations")).isEqualTo(BUNDLED_MIGRATION_COUNT);
	}

	@Test
	void releasesTheLockAfterMigratingAndAfterAFailure(@TempDir Path directory) throws Exception {
		bundledMigrator().migrate();
		assertThat(lockCount()).isZero();

		Files.writeString(directory.resolve("V1__broken.sql"), "CREATE TABLE broken (id NoSuchType) ENGINE = Memory");
		String pattern = "file:" + directory + "/V*.sql";
		assertThatThrownBy(() -> new ClickHouseMigrator(client, pattern).migrate()).isInstanceOf(IllegalStateException.class);
		assertThat(lockCount()).isZero();
	}

	@Test
	void breaksALockWhoseLeaseExpired() throws Exception {
		createLock("crashed-run", "now64(3, 'UTC') - toIntervalSecond(1)");

		new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN, Duration.ofSeconds(30),
			Duration.ofSeconds(1)).migrate();

		assertThat(count("SELECT count() FROM schema_migrations")).isEqualTo(BUNDLED_MIGRATION_COUNT);
		assertThat(lockCount()).isZero();
	}

	@Test
	void regressionActiveMigrationCannotLoseItsLockToAStaleTakeover(@TempDir Path directory) throws Exception {
		Files.writeString(directory.resolve("V1__test.sql"), "CREATE TABLE IF NOT EXISTS test (id UInt8) ENGINE = Memory");
		String pattern = "file:" + directory + "/V*.sql";
		CountDownLatch ownerEntered = new CountDownLatch(1);
		CountDownLatch releaseOwner = new CountDownLatch(1);
		CountDownLatch successorReady = new CountDownLatch(1);
		CountDownLatch releaseSuccessor = new CountDownLatch(1);
		AtomicBoolean successorEntered = new AtomicBoolean();
		Client ownerClient = pauseBeforeBookkeeping(ownerEntered, releaseOwner, new AtomicBoolean());
		Client successorClient = pauseBeforeBookkeeping(successorReady, releaseSuccessor, successorEntered);
		ClickHouseMigrator owner = new ClickHouseMigrator(ownerClient, pattern);
		ClickHouseMigrator contender = new ClickHouseMigrator(successorClient, pattern, Duration.ZERO, Duration.ZERO);

		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			try {
				Future<?> ownerRun = executor.submit(owner::migrate);
				assertThat(ownerEntered.await(15, TimeUnit.SECONDS)).isTrue();
				assertThat(lockCount()).isEqualTo(1);

				Future<?> successorRun = executor.submit(() -> {
					try {
						contender.migrate();
					} catch (IllegalStateException exception) {
						assertThat(exception).hasMessageContaining("migration lock");
					} finally {
						successorReady.countDown();
					}
				});
				assertThat(successorReady.await(15, TimeUnit.SECONDS)).isTrue();
				releaseOwner.countDown();
				ownerRun.get(15, TimeUnit.SECONDS);

				assertSoftly((assertions) -> {
					assertions.assertThat(successorEntered).as("a second runner entered while the owner was active").isFalse();
					if (successorEntered.get()) {
						assertions.assertThat(lockCount()).as("the old owner dropped the successor's active lock")
							.isEqualTo(1);
					}
				});
				releaseSuccessor.countDown();
				successorRun.get(15, TimeUnit.SECONDS);
			} finally {
				releaseOwner.countDown();
				releaseSuccessor.countDown();
			}
		}
	}

	private Client pauseBeforeBookkeeping(CountDownLatch entered, CountDownLatch release, AtomicBoolean applying) {
		Client pausingClient = mock(Client.class, delegatesTo(client));
		doAnswer((invocation) -> {
			applying.set(true);
			entered.countDown();
			assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
			return client.execute(invocation.<String>getArgument(0));
		}).when(pausingClient).execute(startsWith("CREATE TABLE IF NOT EXISTS schema_migrations"));
		return pausingClient;
	}

	@Test
	void regressionLockReleasedWhileBeingReadIsNotAnError() throws Exception {
		createLock("finishing-run", "now64(3, 'UTC') + toIntervalSecond(60)");
		AtomicBoolean released = new AtomicBoolean();
		Client releasingClient = mock(Client.class, delegatesTo(client));
		doAnswer((invocation) -> {
			if (released.compareAndSet(false, true)) {
				client.execute("DROP TABLE " + ClickHouseMigrator.LOCK_TABLE).join();
			}
			return client.queryAll(invocation.<String>getArgument(0));
		}).when(releasingClient).queryAll(startsWith("SELECT owner"));

		new ClickHouseMigrator(releasingClient, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).migrate();

		assertThat(count("SELECT count() FROM schema_migrations")).isEqualTo(BUNDLED_MIGRATION_COUNT);
		assertThat(lockCount()).isZero();
	}

	@Test
	void concurrentRunnersApplyEachMigrationOnce() throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(3);
		try {
			List<Future<?>> runs = new ArrayList<>();
			for (int index = 0; index < 3; index++) {
				runs.add(executor.submit(() -> bundledMigrator().migrate()));
			}
			for (Future<?> run : runs) {
				run.get(2, TimeUnit.MINUTES);
			}
		} finally {
			executor.shutdownNow();
		}

		assertThat(count("SELECT count() FROM schema_migrations")).isEqualTo(BUNDLED_MIGRATION_COUNT);
	}

	private static int bundledMigrationCount() {
		try {
			return new PathMatchingResourcePatternResolver().getResources(ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).length;
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}

	private long lockCount() {
		return count("SELECT count() FROM system.tables WHERE database = currentDatabase() AND name = '"
			+ ClickHouseMigrator.LOCK_TABLE + "'");
	}

	private void createLock(String owner, String leaseExpression) {
		client.execute("CREATE TABLE " + ClickHouseMigrator.LOCK_TABLE + " ENGINE = Memory AS SELECT '" + owner
			+ "' AS owner, " + leaseExpression + " AS lease_expires_at").join();
	}
}
