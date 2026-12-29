package cc.fascinated.prism.analytics.clickhouse.rebuild;

import cc.fascinated.prism.analytics.clickhouse.maintenance.ClickHouseMutations;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupWriter;
import cc.fascinated.prism.common.persistence.AdvisoryLocks;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.command.CommandSettings;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves the {@code events} table to its current shape (sort key, codecs, skip indexes) without losing a row: history is
 * copied in slices while ingest keeps writing to the old table, ingest is then paused for a few seconds while the last
 * rows are copied and the tables and views are swapped, and the new table is compared with the old one before the old
 * one is dropped.
 * <p>
 * The state lives in Postgres and every step can repeat. A slice that was cut short is discarded and copied again,
 * because every row of the new table at or after the copy's watermark is a leftover of it; the swap continues at its
 * recorded step. Nothing is written to the new table except by this class, and mutations of {@code events} are held off
 * by {@link EventsRebuildGate} while the copy runs.
 * <p>
 * Only one run may work on the rebuild at a time, whichever instance runs it. Each unit runs in one transaction that
 * first takes the {@value #LOCK_KEY} advisory lock and does nothing if another run holds it. The lock is held for the
 * whole unit, including the ClickHouse statements, and every change of progress runs in that transaction, so a run
 * whose connection was lost cannot record progress. Before each ClickHouse statement that changes shared state, the run
 * confirms its connection still works; a run that cannot confirm stops before the statement.
 */
@Service
@DependsOn("clickHouseMigrator")
public final class EventsRebuildService {

	private static final Logger LOGGER = LoggerFactory.getLogger(EventsRebuildService.class);
	private static final String COLUMNS = "project_id, event_name, timestamp, received_at, value, actor_id, actor_kind, "
		+ "retention_days, properties, ingest_group";
	private static final String ROW_HASH = "cityHash64(ingest_group, project_id, event_name, timestamp, received_at, value, actor_id, "
		+ "actor_kind, retention_days, toJSONString(properties))";
	private static final String RECEIVED_FROM = "received_at >= fromUnixTimestamp64Milli({fromMillis:Int64})";
	private static final String QUERY_ID_PREFIX = "prism-events-rebuild-";
	private static final double DISK_HEADROOM = 1.25;
	private static final Duration VERIFY_EXPIRY_MARGIN = Duration.ofHours(1);
	/**
	 * The advisory lock every unit of the rebuild takes. Its key is distinct from the actor publication keys, so the two never
	 * contend.
	 */
	private static final String LOCK_KEY = "events-rebuild";

	private final Client client;
	private final ClickHouseMutations mutations;
	private final EventsRebuildRepository repository;
	private final IngestGroupWriter ingestGroupWriter;
	private final AdvisoryLocks advisoryLocks;
	private final Runnable fence;
	private final TransactionTemplate transactionTemplate;
	private final EventsRebuildProperties properties;
	private final Clock clock;

	/**
	 * Creates the service and, on a database that holds no event yet, swaps the tables at once.
	 *
	 * @param client the ClickHouse client the copy runs on
	 * @param mutations runs the deletion of a cut-short slice
	 * @param repository the persisted rebuild state
	 * @param ingestGroupWriter finishes ingest groups before the tables are swapped
	 * @param advisoryLocks takes the rebuild lock and confirms it is still held
	 * @param transactionManager runs each unit in one transaction, which holds the rebuild lock
	 * @param properties the limits of the copy
	 * @param clock the time the copy follows
	 */
	public EventsRebuildService(Client client, ClickHouseMutations mutations, EventsRebuildRepository repository,
		IngestGroupWriter ingestGroupWriter, AdvisoryLocks advisoryLocks, PlatformTransactionManager transactionManager,
		EventsRebuildProperties properties, Clock clock) {
		this.client = client;
		this.mutations = mutations;
		this.repository = repository;
		this.ingestGroupWriter = ingestGroupWriter;
		this.advisoryLocks = advisoryLocks;
		this.fence = advisoryLocks::confirmHeld;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.properties = properties;
		this.clock = clock;
		adoptWithoutCopy();
	}

	/**
	 * Finishes the rebuild without a copy for a database whose {@code events} table has the new shape already or holds no
	 * row, which is a new install. Runs at startup, before ingest is served, under the rebuild lock: when another instance
	 * holds it, that instance does the adoption and this one skips it.
	 */
	private void adoptWithoutCopy() {
		transactionTemplate.executeWithoutResult((status) -> {
			if (!advisoryLocks.tryLock(LOCK_KEY) || repository.phase() != EventsRebuildPhase.PENDING) {
				return;
			}
			if (EventsTableSwitch.hasTargetShape(client, EventsTableSwitch.EVENTS)) {
				EventsTableSwitch.dropViews(client, fence);
				EventsTableSwitch.createViews(client, fence);
				fence.run();
				repository.finishWithoutCopy();
			} else if (EventsTableSwitch.switchIfEmpty(client, fence)) {
				LOGGER.info("The events table was empty and has been replaced by the rebuilt one");
				repository.finishWithoutCopy();
			}
		});
	}

	/**
	 * Does the next unit of work: one slice of the copy, or one step of the swap. The unit runs in one transaction that
	 * holds the rebuild lock; when another run holds the lock, this one returns at once and changes nothing.
	 * <p>
	 * A failed verification is thrown only after its transaction has committed, so the {@code VERIFY_FAILED} phase is kept.
	 *
	 * @return {@code true} when more work can follow at once, {@code false} when the rebuild is finished, waiting or
	 * another run holds the lock
	 * @throws IllegalStateException when the rebuilt table differs from the old one
	 */
	public boolean runNextUnit() {
		UnitResult result = transactionTemplate.execute((status) -> runUnderLock());
		if (result.failure() != null) {
			throw result.failure();
		}
		return result.moreWork();
	}

	/**
	 * Runs one unit once the rebuild lock is held. It reads the state only after taking the lock, so the state it reads is
	 * the one the previous lock holder committed.
	 */
	private UnitResult runUnderLock() {
		if (!advisoryLocks.tryLock(LOCK_KEY)) {
			return UnitResult.of(false);
		}
		EventsRebuildRow state = repository.findById((short) 1).orElseThrow();
		return switch (state.getPhase()) {
			case PENDING -> UnitResult.of(start());
			case COPYING -> UnitResult.of(copyNextSlice(state));
			case PAUSING -> UnitResult.of(drainIngest(state));
			case SWITCHING -> UnitResult.of(switchTables(state));
			case VERIFYING -> verify(state);
			case VERIFY_FAILED, DONE -> UnitResult.of(false);
		};
	}

	private boolean start() {
		if (!client.queryAll("SELECT 1 FROM system.mutations WHERE database = currentDatabase() AND table = 'events' "
			+ "AND NOT is_done LIMIT 1").isEmpty()) {
			return false;
		}
		requireDiskHeadroom();
		List<GenericRecord> bounds = client.queryAll("SELECT toUnixTimestamp64Milli(min(received_at)) AS first, count() AS total "
			+ "FROM events");
		Instant first = bounds.get(0).getLong("total") == 0 ? null : Instant.ofEpochMilli(bounds.get(0).getLong("first"));
		repository.startCopy(first);
		LOGGER.info("Rebuilding the events table: copying from {}", first);
		return true;
	}

	private void requireDiskHeadroom() {
		long used = client.queryAll("SELECT sum(bytes_on_disk) AS used FROM system.parts WHERE database = currentDatabase() "
			+ "AND table = 'events' AND active").get(0).getLong("used");
		long free = client.queryAll("SELECT min(free_space) AS free FROM system.disks WHERE name IN (SELECT arrayJoin(disks) "
			+ "FROM system.storage_policies WHERE policy_name = (SELECT storage_policy FROM system.tables "
			+ "WHERE database = currentDatabase() AND name = 'events_v2'))").get(0).getLong("free");
		if (free < used * DISK_HEADROOM) {
			throw new IllegalStateException("Rebuilding the events table needs about " + (long) (used * DISK_HEADROOM)
				+ " bytes of free disk next to the " + used + " bytes it uses, but only " + free + " are free");
		}
	}

	private boolean copyNextSlice(EventsRebuildRow state) {
		Instant from = state.getCopiedUntil();
		Instant horizon = clock.instant().minus(properties.lag());
		if (from == null || Duration.between(from, horizon).compareTo(properties.finalWindow()) <= 0) {
			repository.pause(clock.instant());
			LOGGER.info("Rebuilding the events table: caught up to {}, pausing ingest", from);
			return true;
		}
		if (activeParts("events_v2") > properties.maxActiveParts()) {
			return false;
		}
		Instant to = from.plus(properties.sliceSpan()).isBefore(horizon) ? from.plus(properties.sliceSpan()) : horizon;
		long started = System.nanoTime();
		if (!copySlice(state, from, to)) {
			return false;
		}
		repository.finishSlice(to);
		LOGGER.info("Rebuilding the events table: copied {} to {} in {} ms", from, to,
			Duration.ofNanos(System.nanoTime() - started).toMillis());
		return true;
	}

	private long activeParts(String table) {
		return client.queryAll("SELECT count() AS parts FROM system.parts WHERE database = currentDatabase() "
			+ "AND table = {table:String} AND active", Map.of("table", table)).get(0).getLong("parts");
	}

	private void endQuery(String queryId) {
		try {
			client.execute("KILL QUERY WHERE query_id = {queryId:String} SYNC", Map.of("queryId", queryId)).join();
		} catch (RuntimeException exception) {
			if (!ClickHouseFailures.isNothingToKill(exception)) {
				throw exception;
			}
		}
	}

	/**
	 * Copies the rows received from an instant, up to another one or without an end, after discarding what an earlier,
	 * cut-short attempt left in the new table. The slice is opened first, as a compare-and-set on the state the caller
	 * read, so a run that lost the race copies nothing. Each ClickHouse statement that writes is preceded by a fence.
	 *
	 * @return {@code false} when the state had moved on and nothing was copied
	 */
	private boolean copySlice(EventsRebuildRow state, Instant from, Instant to) {
		Instant start = from == null ? Instant.EPOCH : from;
		String queryId = QUERY_ID_PREFIX + start.toEpochMilli();
		if (repository.openSlice(state.getPhase().name(), state.getSwitchStep(), state.isSliceOpen(), state.getCopiedUntil())
			== 0) {
			LOGGER.info("Rebuilding the events table: the state moved on, so this run copies nothing");
			return false;
		}
		fence.run();
		if (state.isSliceOpen()) {
			endQuery(queryId);
			mutations.delete("DELETE FROM events_v2 WHERE " + RECEIVED_FROM, Map.of("fromMillis", start.toEpochMilli()));
		}
		EventsTableSwitch.addIngestGroup(client, fence);
		Map<String, Object> parameters = new HashMap<>(Map.of("fromMillis", start.toEpochMilli()));
		String upperBound = "";
		if (to != null) {
			upperBound = " AND received_at < fromUnixTimestamp64Milli({toMillis:Int64})";
			parameters.put("toMillis", to.toEpochMilli());
		}
		CommandSettings settings = new CommandSettings();
		settings.setQueryId(queryId);
		settings.setOption("socket_timeout", properties.copyTimeout().toMillis());
		settings.serverSetting("insert_deduplicate", "0");
		settings.serverSetting("async_insert", "0");
		settings.serverSetting("max_threads", String.valueOf(properties.maxThreads()));
		settings.serverSetting("max_insert_threads", String.valueOf(properties.maxThreads()));
		settings.serverSetting("max_memory_usage", String.valueOf(properties.maxMemoryBytes()));
		settings.serverSetting("max_execution_time", String.valueOf(properties.copyTimeout().toSeconds()));
		client.execute("INSERT INTO events_v2 (" + COLUMNS + ") SELECT " + COLUMNS + " FROM events WHERE " + RECEIVED_FROM
			+ upperBound, parameters, settings).join();
		return true;
	}

	/**
	 * Waits until the pause that ingest honours has been in place for the gate wait, so writes it already accepted reach the
	 * old table, finishes the ingest groups a crash left behind, because the new table does not know their deduplication
	 * tokens, then moves on to the swap. The pause was committed by the unit before this one, so ingest sees it before
	 * this unit waits.
	 */
	private boolean drainIngest(EventsRebuildRow state) {
		Duration remaining = Duration.between(clock.instant(), state.getPausedAt().plus(properties.gateWait()));
		if (!remaining.isNegative() && !remaining.isZero()) {
			try {
				Thread.sleep(remaining);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				return false;
			}
		}
		fence.run();
		client.execute("SYSTEM FLUSH ASYNC INSERT QUEUE").join();
		ingestGroupWriter.finishAll();
		repository.move(EventsRebuildPhase.PAUSING, EventsRebuildPhase.SWITCHING);
		return true;
	}

	private boolean switchTables(EventsRebuildRow state) {
		switch (state.getSwitchStep()) {
			case 0 -> {
				if (!copySlice(state, state.getCopiedUntil(), null)) {
					return false;
				}
				repository.finishFinalSlice();
			}
			case 1 -> {
				EventsTableSwitch.dropViews(client, fence);
				repository.finishSwitchStep(2);
			}
			case 2 -> {
				EventsTableSwitch.exchange(client, fence);
				repository.finishSwitchStep(3);
			}
			case 3 -> {
				EventsTableSwitch.execute(client, fence, "RENAME TABLE IF EXISTS events_v2 TO events_old");
				repository.finishSwitchStep(4);
			}
			default -> {
				EventsTableSwitch.createViews(client, fence);
				repository.resume(clock.instant());
				LOGGER.info("Rebuilding the events table: swapped, ingest resumed");
			}
		}
		return true;
	}

	/**
	 * Compares both tables partition by partition over the rows that were received before ingest resumed and do not
	 * expire within the next hour, so a time-to-live merge on either side cannot cause a difference. A difference is
	 * recorded as {@code VERIFY_FAILED} and reported as an exception only after that is committed.
	 */
	private UnitResult verify(EventsRebuildRow state) {
		Instant expiresAfter = clock.instant().plus(VERIFY_EXPIRY_MARGIN);
		Map<String, Object> parameters = Map.of("switchedMillis", state.getSwitchedAt().toEpochMilli(),
			"expiresMillis", expiresAfter.toEpochMilli());
		Map<Long, List<String>> rebuilt = fingerprints("events", parameters);
		Map<Long, List<String>> replaced = fingerprints("events_old", parameters);
		if (!rebuilt.equals(replaced)) {
			repository.move(EventsRebuildPhase.VERIFYING, EventsRebuildPhase.VERIFY_FAILED);
			return new UnitResult(false, new IllegalStateException("The rebuilt events table differs from the old one "
				+ "(partition, rows, hash): " + rebuilt + " against " + replaced + ". The old table is kept as events_old"));
		}
		EventsTableSwitch.execute(client, fence, "DROP TABLE IF EXISTS events_old SYNC");
		repository.move(EventsRebuildPhase.VERIFYING, EventsRebuildPhase.DONE);
		LOGGER.info("Rebuilding the events table: verified {} partitions, old table dropped", rebuilt.size());
		return UnitResult.of(false);
	}

	private Map<Long, List<String>> fingerprints(String table, Map<String, Object> parameters) {
		QuerySettings settings = new QuerySettings();
		settings.serverSetting("max_threads", String.valueOf(properties.maxThreads()));
		settings.serverSetting("max_memory_usage", String.valueOf(properties.maxMemoryBytes()));
		Map<Long, List<String>> result = new TreeMap<>();
		for (GenericRecord row : client.queryAll("SELECT toYYYYMM(timestamp) AS partition, count() AS total, "
			+ "toString(sum(" + ROW_HASH + ")) AS hash FROM " + table + " WHERE received_at < fromUnixTimestamp64Milli({switchedMillis:Int64}) "
			+ "AND timestamp + toIntervalDay(retention_days) > fromUnixTimestamp64Milli({expiresMillis:Int64}) "
			+ "GROUP BY partition", parameters, settings)) {
			result.put(row.getLong("partition"), List.of(row.getString("total"), row.getString("hash")));
		}
		return result;
	}

	/**
	 * What a unit reports to its task. The failure is thrown only after the unit's transaction has committed, so a state the
	 * unit recorded before failing is kept.
	 *
	 * @param moreWork whether more work can follow at once
	 * @param failure the error to report once the unit has committed, or {@code null}
	 */
	private record UnitResult(boolean moreWork, IllegalStateException failure) {

		static UnitResult of(boolean moreWork) {
			return new UnitResult(moreWork, null);
		}
	}
}
