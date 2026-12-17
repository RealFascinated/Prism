package cc.fascinated.prism.analytics.clickhouse.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.TestImages;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.testcontainers.clickhouse.ClickHouseContainer;

class ClickHouseMigratorTests {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE);
	private static final int BUNDLED_MIGRATION_COUNT = bundledMigrationCount();
	private static Client client;

	@BeforeAll
	static void startContainer() {
		CLICKHOUSE.start();
		client = new Client.Builder()
			.addEndpoint(CLICKHOUSE.getHttpUrl())
			.setUsername(CLICKHOUSE.getUsername())
			.setPassword(CLICKHOUSE.getPassword())
			.setDefaultDatabase(CLICKHOUSE.getDatabaseName())
			.build();
	}

	@AfterAll
	static void stopContainer() {
		client.close();
		CLICKHOUSE.stop();
	}

	@BeforeEach
	void dropEverything() {
		for (GenericRecord table : client.queryAll("SELECT name FROM system.tables WHERE database = currentDatabase()")) {
			client.execute("DROP TABLE IF EXISTS " + table.getString(1)).join();
		}
	}

	private ClickHouseMigrator bundledMigrator() {
		return new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN);
	}

	private static final DateTimeFormatter HOUR_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	private static String at(LocalDateTime hour, int minute) {
		return HOUR_FORMAT.format(hour.plusMinutes(minute));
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
	void createsEventsColumnsIndexesAndSettings() {
		bundledMigrator().migrate();

		assertThat(count("SELECT count() FROM system.columns WHERE database = currentDatabase() AND table = 'events' "
			+ "AND name LIKE 'prop%'")).isEqualTo(1);
		assertThat(count("SELECT count() FROM system.columns WHERE database = currentDatabase() AND table = 'events' "
			+ "AND name = 'properties' AND type LIKE 'JSON%'")).isEqualTo(1);
		assertThat(count("SELECT count() FROM system.data_skipping_indices WHERE database = currentDatabase() "
			+ "AND table = 'events' AND name = 'received_at_minmax'")).isEqualTo(1);

		String createStatement = client.queryAll("SHOW CREATE TABLE events").get(0).getString(1);
		assertThat(createStatement)
			.contains("PARTITION BY toYYYYMM(timestamp)")
			.contains("non_replicated_deduplication_window = 1000000")
			.contains("TTL timestamp + toIntervalDay(retention_days)");
	}

	@Test
	void rollsUpInsertedEventsIntoHourlyTable() {
		bundledMigrator().migrate();
		String projectId = "00000000-0000-0000-0000-000000000001";
		// Recent timestamps are required: rows older than retention_days are dropped by the TTL as they are written.
		LocalDateTime firstHour = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.HOURS).minusHours(3);
		LocalDateTime secondHour = firstHour.plusHours(1);
		client.execute("INSERT INTO events (project_id, event_name, timestamp, value, retention_days) VALUES "
			+ "('" + projectId + "', 'purchase', '" + at(firstHour, 5) + "', 10, 30), "
			+ "('" + projectId + "', 'purchase', '" + at(firstHour, 55) + "', 4, 30), "
			+ "('" + projectId + "', 'purchase', '" + at(secondHour, 0) + "', NULL, 30), "
			+ "('" + projectId + "', 'login', '" + at(firstHour, 10) + "', NULL, 30)").join();

		List<GenericRecord> rows = client.queryAll("SELECT event_name, toString(hour) AS hour, sum(event_count) AS event_count, "
			+ "sum(value_count) AS value_count, sum(value_sum) AS value_sum, min(value_min) AS value_min, "
			+ "max(value_max) AS value_max FROM events_hourly GROUP BY event_name, hour ORDER BY event_name, hour");

		assertThat(rows).hasSize(3);
		GenericRecord login = rows.get(0);
		assertThat(login.getString("event_name")).isEqualTo("login");
		assertThat(login.getLong("event_count")).isEqualTo(1);
		assertThat(login.getLong("value_count")).isZero();
		assertThat(login.getObject("value_min")).isNull();
		assertThat(login.getObject("value_max")).isNull();

		GenericRecord purchaseTenOClock = rows.get(1);
		assertThat(purchaseTenOClock.getString("hour")).isEqualTo(HOUR_FORMAT.format(firstHour));
		assertThat(purchaseTenOClock.getLong("event_count")).isEqualTo(2);
		assertThat(purchaseTenOClock.getLong("value_count")).isEqualTo(2);
		assertThat(purchaseTenOClock.getDouble("value_sum")).isEqualTo(14.0);
		assertThat(purchaseTenOClock.getDouble("value_min")).isEqualTo(4.0);
		assertThat(purchaseTenOClock.getDouble("value_max")).isEqualTo(10.0);

		GenericRecord purchaseElevenOClock = rows.get(2);
		assertThat(purchaseElevenOClock.getLong("event_count")).isEqualTo(1);
		assertThat(purchaseElevenOClock.getLong("value_count")).isZero();
		assertThat(purchaseElevenOClock.getDouble("value_sum")).isZero();
		assertThat(purchaseElevenOClock.getObject("value_min")).isNull();
		assertThat(purchaseElevenOClock.getObject("value_max")).isNull();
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

	@Test
	void createsActorDayObjectsWithTheActorKindColumn() {
		bundledMigrator().migrate();

		assertThat(count("SELECT count() FROM system.tables WHERE database = currentDatabase() "
			+ "AND name IN ('actor_activity_names', 'actor_day', 'actor_day_mv', 'actor_day_backfill_progress')"))
			.isEqualTo(4);
		assertThat(count("SELECT count() FROM system.columns WHERE database = currentDatabase() AND table = 'events' "
			+ "AND name = 'actor_kind' AND position(default_expression, 'generic') > 0")).isEqualTo(1);
	}

	@Test
	void actorDayViewWritesOnlyActiveNames() {
		bundledMigrator().migrate();
		String projectId = "00000000-0000-0000-0000-000000000002";
		LocalDateTime hour = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.HOURS).minusHours(3);
		client.execute("INSERT INTO actor_activity_names (project_id, actor_kind, event_name, revision, active) VALUES "
			+ "('" + projectId + "', 'actor', 'purchase', 1, 1), ('" + projectId + "', 'actor', 'login', 1, 0), "
			+ "('" + projectId + "', 'generic', '', 1, 1)").join();

		EventFixtures.insertStoredEvents(client,
			"('" + projectId + "', 'actor', 'purchase', 'a1', '" + at(hour, 5) + "', 30)",
			"('" + projectId + "', 'actor', 'login', 'a1', '" + at(hour, 10) + "', 30)",
			"('" + projectId + "', 'actor', 'purchase', '', '" + at(hour, 15) + "', 30)",
			"('" + projectId + "', 'generic', 'anything', 'g1', '" + at(hour, 20) + "', 30)");

		assertThat(client.queryAll("SELECT actor_kind, event_name FROM actor_day WHERE project_id = '" + projectId
			+ "' ORDER BY actor_kind, event_name"))
			.extracting(record -> record.getString("actor_kind") + "/" + record.getString("event_name"))
			.containsExactly("actor/purchase", "generic/anything");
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
