package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.document.LiveSessions;
import cc.fascinated.prism.analytics.actor.tile.TileStore;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import com.clickhouse.client.api.Client;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Deletes what no kind names any more. An answer may still be reading what it was given before a kind moved on, so
 * something is deleted only after it went unnamed for as long as an answer can take. Every kind counts for itself: one
 * that is closed or keeps failing holds back nothing but its own data.
 */
@Component
public class EngineCleanup {

	private static final String PARTITIONS = "SELECT DISTINCT table, partition FROM system.parts WHERE active "
		+ "AND database = currentDatabase() AND table IN ('actor_history', 'actor_recent')";

	private final KindHeads heads;
	private final TileStore tileStore;
	private final LiveSessions liveSessions;
	private final Client client;
	private final ActorBuildProperties properties;
	private final Clock clock;
	private final Map<Object, Instant> unnamedSince = new HashMap<>();

	/**
	 * @param heads        tells what the kinds name
	 * @param tileStore    deletes old tiles
	 * @param liveSessions deletes old versions of running sessions
	 * @param client       the ClickHouse client
	 * @param properties   how long an answer can take
	 * @param clock        the current time
	 */
	public EngineCleanup(KindHeads heads, TileStore tileStore, LiveSessions liveSessions, Client client,
		ActorBuildProperties properties, Clock clock) {
		this.heads = heads;
		this.tileStore = tileStore;
		this.liveSessions = liveSessions;
		this.client = client;
		this.properties = properties;
		this.clock = clock;
	}

	private record StoredPartition(String table, long generation) {
	}

	private record StoredBuild(long build) {
	}

	/**
	 * Deletes everything that has been unnamed for long enough. What cannot be deleted is tried again by the next run and
	 * does not keep the rest from being deleted.
	 *
	 * @throws IllegalStateException when something could not be deleted, after everything else was
	 */
	public synchronized void run() {
		Set<Object> unnamed = new HashSet<>(partitions()); // before the kinds, so nothing written since is in it
		tileStore.builds().forEach((build) -> unnamed.add(new StoredBuild(build)));
		liveSessions.builds().forEach((build) -> unnamed.add(new StoredBuild(build)));
		List<KindHead> kinds = heads.load();
		for (KindHead head : kinds) {
			unnamed.remove(new StoredPartition("actor_history", head.generation()));
			head.recentGenerations().forEach((generation) -> unnamed.remove(new StoredPartition("actor_recent", generation)));
			unnamed.remove(new StoredBuild(head.build()));
			if (head.jobGeneration() != null) {
				unnamed.remove(new StoredPartition("actor_history", head.jobGeneration()));
				unnamed.remove(new StoredBuild(head.jobGeneration()));
			}
		}
		List<RuntimeException> failures = new ArrayList<>();
		Instant now = clock.instant();
		unnamedSince.keySet().retainAll(unnamed);
		for (Object item : unnamed) {
			if (unnamedSince.computeIfAbsent(item, (key) -> now).plus(properties.readerLifetime()).isAfter(now)) {
				continue;
			}
			attempt(() -> delete(item), failures);
		}
		for (KindHead head : kinds) {
			if (head.isBuilt()) {
				attempt(() -> {
					tileStore.deleteReplaced(head.build(), head.readableFrom(), head.floorDay());
					liveSessions.deleteReplaced(head.build(), head.readableFrom());
				}, failures);
			}
		}
		if (!failures.isEmpty()) {
			throw new IllegalStateException(failures.size() + " deletions failed", failures.getFirst());
		}
	}

	private static void attempt(Runnable deletion, List<RuntimeException> failures) {
		try {
			deletion.run();
		} catch (RuntimeException exception) {
			failures.add(exception);
		}
	}

	private void delete(Object item) {
		if (item instanceof StoredPartition partition) {
			client.execute("ALTER TABLE " + partition.table + " DROP PARTITION {partition:String}",
				Map.of("partition", Long.toString(partition.generation))).join();
		} else if (item instanceof StoredBuild(long build)) {
			tileStore.deleteBuild(build);
			liveSessions.deleteBuild(build);
		}
	}

	private List<StoredPartition> partitions() {
		return client.queryAll(PARTITIONS, Map.of(), ClickHouseQuerySettings.withoutStatistics()).stream()
			.map((record) -> new StoredPartition(record.getString("table"), Long.parseLong(record.getString("partition"))))
			.toList();
	}
}
