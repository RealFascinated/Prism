package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.document.DocumentStore;
import cc.fascinated.prism.analytics.actor.document.LiveSessions;
import cc.fascinated.prism.analytics.actor.engine.ActorEngine;
import cc.fascinated.prism.analytics.actor.engine.ActorEventReader;
import cc.fascinated.prism.analytics.actor.engine.ActorLoader;
import cc.fascinated.prism.analytics.actor.engine.Compactor;
import cc.fascinated.prism.analytics.actor.engine.EngineCleanup;
import cc.fascinated.prism.analytics.actor.engine.EngineJobRunner;
import cc.fascinated.prism.analytics.actor.engine.KindHead;
import cc.fascinated.prism.analytics.actor.engine.KindHeads;
import cc.fascinated.prism.analytics.actor.engine.KindPlan;
import cc.fascinated.prism.analytics.actor.engine.KindPlans;
import cc.fascinated.prism.analytics.actor.engine.KindRebuild;
import cc.fascinated.prism.analytics.actor.engine.Publisher;
import cc.fascinated.prism.analytics.actor.service.maintenance.FirstTouchMaintenance;
import cc.fascinated.prism.analytics.actor.service.maintenance.PartitionResolver;
import cc.fascinated.prism.analytics.actor.service.session.replay.ActorEvent;
import cc.fascinated.prism.analytics.actor.tile.TileStore;
import cc.fascinated.prism.analytics.clickhouse.read.RowBinaryQueries;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Runs the real actor engine on the test's own thread, at the time the test sets and for the test's own projects only, so
 * a test decides when a pass happens and never waits for one.
 */
public final class TestActorEngine {

	private static final int MOST_PASSES = 12;
	private static final int CRASH_ODDS = 12;

	private final TestClock clock;
	private final Set<UUID> projects = new HashSet<>();
	private final ApplicationContext context;
	private final JdbcTemplate jdbcTemplate;
	private Random crashes;
	private Failing failing;
	private int crashCount;
	private int mostShards;
	private long mostGroupsRead;
	private final Map<String, Long> eventsReplayedWith = new HashMap<>();
	private ActorEngine engine;

	/**
	 * Creates an engine that takes the lease over from the one before it.
	 *
	 * @param context supplies everything the engine is made of
	 * @param now the engine's time until {@link #passAt} moves it
	 */
	public TestActorEngine(ApplicationContext context, Instant now) {
		this.context = context;
		clock = new TestClock(now);
		jdbcTemplate = context.getBean(JdbcTemplate.class);
		start();
	}

	/** What the engine asks for that a test can let fail. */
	public enum Failing {
		/** Reading new events, as when ClickHouse is overloaded. */
		FEED,
		FRONTIER,
		HEADS
	}

	private void failIf(Failing asked) {
		if (failing == asked) {
			throw new IllegalStateException("simulated failure");
		}
	}

	/** Stands for a backend that dies: nothing in the engine catches it. */
	private static final class SimulatedCrash extends Error {

		private static final long serialVersionUID = 1L;
	}

	/** Shows the engine the test's own projects only, and fails some of its commits when the test wants that. */
	private final class TestHeads extends KindHeads {

		private TestHeads() {
			super(jdbcTemplate);
		}

		@Override
		public List<KindHead> load() {
			failIf(Failing.HEADS);
			return super.load().stream().filter((head) -> projects.contains(head.projectId())).toList();
		}

		@Override
		public List<MarkedJob> markedJobs() {
			return super.markedJobs().stream().filter((mark) -> projects.contains(mark.kind().projectId())).toList();
		}

		@Override
		public boolean[] replace(UUID owner, List<Replacement> replacements) {
			return commit(() -> super.replace(owner, replacements));
		}

		@Override
		public boolean activate(UUID owner, Replacement replacement, long rulesRevision) {
			return commit(() -> super.activate(owner, replacement, rulesRevision));
		}

		private <T> T commit(Supplier<T> write) {
			int outcome = crashes == null ? -1 : crashes.nextInt(CRASH_ODDS);
			if (outcome == 0) {
				crashCount++;
				throw new SimulatedCrash();
			}
			if (outcome == 1) {
				throw new IllegalStateException("simulated refusal of a commit");
			}
			T result = write.get();
			if (outcome == 2) {
				crashCount++;
				throw new SimulatedCrash();
			}
			return result;
		}
	}

	private void start() {
		jdbcTemplate.update("UPDATE actor_engine_lease SET expires_at = '-infinity'");
		KindHeads heads = new TestHeads();
		ActorEventReader eventReader = new ActorEventReader(context.getBean(RowBinaryQueries.class)) {

			@Override
			public void readGroups(long after, long upTo, Collection<KindPlan> plans, Consumer<ActorEvent> consumer) {
				failIf(Failing.FEED);
				mostGroupsRead = Math.max(mostGroupsRead, upTo - after);
				super.readGroups(after, upTo, plans, consumer);
			}

			@Override
			public void readGroups(UUID projectId, String actorKind, KindPlan plan, long after, long upTo,
				Consumer<ActorEvent> consumer) {
				mostGroupsRead = Math.max(mostGroupsRead, upTo - after);
				super.readGroups(projectId, actorKind, plan, after, upTo, consumer);
			}

			@Override
			public void readActors(UUID projectId, String actorKind, KindPlan plan, Map<String, Long> readFrom, long upTo,
				long most, Consumer<ActorEvent> consumer) {
				AtomicLong events = new AtomicLong();
				super.readActors(projectId, actorKind, plan, readFrom, upTo, most, (event) -> {
					events.incrementAndGet();
					consumer.accept(event);
				});
				readFrom.keySet().forEach((actorId) -> eventsReplayedWith.put(actorId, events.get()));
			}

			@Override
			public void readSlice(UUID projectId, String actorKind, KindPlan plan, Slice slice,
				Consumer<ActorEvent> consumer) {
				mostShards = Math.max(mostShards, slice.shard().count());
				super.readSlice(projectId, actorKind, plan, slice, consumer);
			}
		};
		IngestGroupLog ingestGroupLog = new IngestGroupLog(jdbcTemplate, context.getBean(PlatformTransactionManager.class)) {

			@Override
			public Frontier frontier() {
				failIf(Failing.FRONTIER);
				return super.frontier();
			}
		};
		ActorBuildProperties properties = context.getBean(ActorBuildProperties.class);
		KindPlans plans = context.getBean(KindPlans.class);
		DocumentStore documentStore = context.getBean(DocumentStore.class);
		LiveSessions liveSessions = context.getBean(LiveSessions.class);
		TileStore tileStore = context.getBean(TileStore.class);
		Client client = context.getBean(Client.class);
		KindRebuild rebuild = new KindRebuild(eventReader, documentStore, tileStore, liveSessions,
			context.getBean(FirstTouchMaintenance.class), plans, context.getBean(PackRegistry.class),
			context.getBean(PartitionResolver.class), ingestGroupLog, properties, clock);
		engine = new ActorEngine(heads, plans, eventReader, documentStore, liveSessions,
			new ActorLoader(documentStore, liveSessions, eventReader, properties),
			new Publisher(heads, tileStore, liveSessions, context.getBean(PlatformTransactionManager.class)),
			new Compactor(client, properties), rebuild,
			new EngineCleanup(heads, tileStore, liveSessions, client, properties, clock), new CallerRunner(), ingestGroupLog,
			properties, clock);
	}

	/**
	 * Lets the engine die or fail at some of its commits, right before or right after the database took one, until
	 * {@link #stopCrashing}. A dead engine is replaced by a new one, as after a restart.
	 *
	 * @param random picks the commits
	 */
	public void crashAtSomeCommits(Random random) {
		crashes = random;
	}

	/**
	 * Lets every commit succeed again.
	 *
	 * @return how often the engine died
	 */
	public int stopCrashing() {
		crashes = null;
		return crashCount;
	}

	/**
	 * @return into how many parts a rebuild has split its actors at most, to stay within its memory
	 */
	public int mostShards() {
		return mostShards;
	}

	/**
	 * @return how many ingest groups were read at once at most
	 */
	public long mostGroupsRead() {
		return mostGroupsRead;
	}

	/**
	 * @return the most events that were in memory at once when the last replays of the actors were done
	 */
	public long mostEventsReplayed() {
		return Collections.max(eventsReplayedWith.values());
	}

	/**
	 * Lets something the engine needs fail from now on.
	 *
	 * @param what what fails
	 */
	public void fail(Failing what) {
		failing = what;
	}

	/**
	 * Runs one pass at the current time.
	 */
	public void tick() {
		if (crashes == null) {
			engine.tick();
			return;
		}
		try {
			engine.tick();
		} catch (SimulatedCrash crash) {
			start();
		} catch (IllegalStateException refused) {
			assertThat(refused).hasMessage("simulated refusal of a commit");
		}
	}

	/**
	 * Works on the project from now on, until nothing of it is left to do.
	 *
	 * @param project the project, whose kinds are built from the events stored so far
	 */
	public void publish(UUID project) {
		follow(project);
		settle();
	}

	/**
	 * Works on the project from the next pass on.
	 *
	 * @param project the project
	 */
	public void follow(UUID project) {
		projects.add(project);
	}

	/**
	 * Runs passes until every kind is built and no compaction or rebuild is waiting.
	 */
	public void settle() {
		for (int pass = 0; pass < MOST_PASSES; pass++) {
			tick();
			if (unsettledKinds() == 0) {
				return;
			}
		}
		throw new AssertionError("The engine did not settle in " + MOST_PASSES + " passes");
	}

	/**
	 * Runs passes a minute apart, as a failed rebuild is only repeated that often, until everything stored is published and
	 * nothing is waiting. A kind that failed is left alone for some passes.
	 *
	 * @param start the time of the first pass
	 * @return the time of the last pass
	 */
	public Instant settleFrom(Instant start) {
		Instant now = start;
		for (int pass = 0; pass < MOST_PASSES; pass++) {
			passAt(now);
			if (unsettledKinds() == 0 && unreadGroups() == 0) {
				return now;
			}
			now = now.plusSeconds(61);
		}
		throw new AssertionError("The engine did not settle in " + MOST_PASSES + " passes");
	}

	/**
	 * Runs a pass, and another at the same time that commits what the first one started.
	 *
	 * @param now the time of the pass
	 */
	public void passAt(Instant now) {
		clock.set(now);
		tick();
		tick();
	}

	public void setTime(Instant now) {
		clock.set(now);
	}

	private long unsettledKinds() {
		return projects.stream().mapToLong((project) -> jdbcTemplate.queryForObject("""
			SELECT count(*) FROM actor_kinds WHERE project_id = ? AND NOT fenced
				AND (build = 0 OR pending_rules IS NOT NULL OR job_generation IS NOT NULL)
			""", Long.class, project)).sum();
	}

	private long unreadGroups() {
		long stored = context.getBean(IngestGroupLog.class).frontier().group();
		return projects.stream().mapToLong((project) -> jdbcTemplate.queryForObject(
			"SELECT count(*) FROM actor_kinds WHERE project_id = ? AND NOT fenced AND ingest_cursor < ?", Long.class, project,
			stored)).sum();
	}

	/** Finishes a job before {@code submit} returns. */
	private static final class CallerRunner extends EngineJobRunner {

		@Override
		public <T> Future<T> submit(Callable<T> job) {
			try {
				return CompletableFuture.completedFuture(job.call());
			} catch (Exception exception) {
				return CompletableFuture.failedFuture(exception);
			}
		}
	}
}
