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
import com.clickhouse.client.api.query.GenericRecord;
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
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
	void appliesAllMigrationsAndIsIdempotent() {
		bundledMigrator().migrate();
		bundledMigrator().migrate();

		List<GenericRecord> applied = client.queryAll("SELECT version FROM schema_migrations ORDER BY version");
		assertThat(applied).extracting(record -> record.getInteger("version")).containsExactlyElementsOf(
			IntStream.rangeClosed(1, BUNDLED_MIGRATION_COUNT).boxed().toList());
		assertThat(count("SELECT count() FROM system.tables WHERE database = currentDatabase() "
			+ "AND name IN ('events', 'events_hourly', 'events_hourly_mv')")).isEqualTo(3);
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
	void namesTheFailingMigrationFile(@TempDir Path directory) throws Exception {
		Files.writeString(directory.resolve("V1__broken.sql"), "CREATE TABLE broken (id NoSuchType) ENGINE = Memory");
		String pattern = "file:" + directory + "/V*.sql";

		assertThatThrownBy(() -> new ClickHouseMigrator(client, pattern).migrate())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("V1__broken.sql");
	}

	@Test
	void recoversWhenACrashLeftDdlWithoutBookkeeping() throws Exception {
		bundledMigrator().migrate();
		client.execute("DELETE FROM schema_migrations WHERE version >= 2").join();

		bundledMigrator().migrate();

		assertThat(count("SELECT count() FROM schema_migrations")).isEqualTo(BUNDLED_MIGRATION_COUNT);
	}

	@Test
	void toleratesRemoveTtlOnATableWithoutTtl(@TempDir Path directory) throws Exception {
		Files.writeString(directory.resolve("V1__create.sql"), "CREATE TABLE no_ttl (id UInt8) ENGINE = MergeTree ORDER BY id");
		Files.writeString(directory.resolve("V2__remove_ttl.sql"), "-- nothing to remove\nALTER TABLE no_ttl REMOVE TTL;");

		new ClickHouseMigrator(client, "file:" + directory + "/V*.sql").migrate();

		assertThat(count("SELECT count() FROM schema_migrations")).isEqualTo(2);
	}

	@Test
	void stillFailsOnOtherErrorsFromAlterStatements(@TempDir Path directory) throws Exception {
		Files.writeString(directory.resolve("V1__bad_alter.sql"), "ALTER TABLE missing_table REMOVE TTL");

		assertThatThrownBy(() -> new ClickHouseMigrator(client, "file:" + directory + "/V*.sql").migrate())
			.isInstanceOf(IllegalStateException.class);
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
	void failsWhenAnotherRunnerKeepsTheLock() {
		createLock("other-run", "now64(3, 'UTC') + toIntervalHour(1)");

		assertThatThrownBy(() -> new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN,
			Duration.ofSeconds(2), Duration.ofHours(1)).migrate())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("migration lock");
		assertThat(lockCount()).isEqualTo(1);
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
