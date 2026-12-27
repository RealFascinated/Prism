package cc.fascinated.prism.analytics.query.service.actor;

import static cc.fascinated.prism.analytics.game.minecraft.MinecraftProjects.PLAYER_KIND;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.game.minecraft.MinecraftProjects;
import cc.fascinated.prism.analytics.game.minecraft.session.MinecraftSessionTopology;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.session.PlayerActivitySql;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindows;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.activity.PlayerActivityResponse;
import cc.fascinated.prism.analytics.query.dto.activity.PlayerActivityResponse.PlayerEvent;
import cc.fascinated.prism.analytics.query.dto.activity.PlayerActivityResponse.PlayerStatistics;
import cc.fascinated.prism.analytics.query.dto.activity.PlayerActivityResponse.PlayerVisit;
import cc.fascinated.prism.analytics.query.dto.activity.PlayerActivityResponse.PlaytimeHour;
import cc.fascinated.prism.analytics.query.service.actor.ActorAnswerCoverageResolver.ActorAnswerCoverage;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.time.TimeRanges;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class PlayerActivityService {

	private final AccessService accessService;
	private final ActorKindService actorKinds;
	private final ActorAnswerCoverageResolver coverage;
	private final QueryRunner runner;
	private final QueryWindows windows;
	private final QueryProperties properties;
	private final Clock clock;

	public PlayerActivityService(AccessService accessService, ActorKindService actorKinds, ActorAnswerCoverageResolver coverage,
		QueryRunner runner, QueryWindows windows, QueryProperties properties, Clock clock) {
		this.accessService = accessService;
		this.actorKinds = actorKinds;
		this.coverage = coverage;
		this.runner = runner;
		this.windows = windows;
		this.properties = properties;
		this.clock = clock;
	}

	public PlayerActivityResponse activity(UUID userId, UUID projectId, UUID playerId, Instant from, Instant to) {
		ProjectView project = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW).project();
		MinecraftProjects.require(project);
		windows.checkRange(from, to);
		ActorRules rules = actorKinds.require(project.getId(), PLAYER_KIND);
		ActorWindow window = ActorQueryService.windowOf(from, to);
		ActorPlan plan = ActorQueryCompiler.planProfileActivity(project.getId(), rules, playerId.toString(), window,
			project.getRetentionDays());
		ActorAnswerCoverage answer = coverage.resolve(project.getId(), project, PLAYER_KIND, window, plan);
		if (!answer.ready()) {
			return new PlayerActivityResponse(answer.status(), from, to, false, List.of(), List.of(), List.of(), null, List.of());
		}
		long start = Math.max(QueryWindows.ceilMillis(from), UtcDays.startOfDay(answer.scan().scanFrom()).toEpochMilli());
		long end = Math.min(QueryWindows.ceilMillis(to), clock.millis());
		if (start >= end) {
			return new PlayerActivityResponse("partial", from, to, false, List.of(), List.of(), List.of(), null, List.of());
		}
		QuerySettings settings = ClickHouseQuerySettings.guardrails(properties);
		ActorStatement statement = PlayerActivitySql.sessions(plan, answer.scan(), start, end, settings);
		QueryResult<ClickHouseRow> rows = runner.run(statement);
		List<PlayerVisit> sessions = new ArrayList<>();
		List<PlayerVisit> visits = new ArrayList<>();
		Map<Long, Hour> hours = new TreeMap<>();
		List<ClickHouseRow> history = rows.subList(0, Math.min(rows.size(), PlayerActivitySql.MAX_VISITS));
		int connectedColumn = rows.column("connected");
		List<Range> backend = backendCoverage(history, connectedColumn, plan.activityStreamIds());
		for (ClickHouseRow row : history) {
			String server = row.getString("partition_key");
			Map<Long, Hour> timeline = server.isEmpty() ? hours : null;
			boolean measured = plan.activityStreamIds().contains(row.getString("stream_id"));
			long[] ranges = row.getLongs(connectedColumn);
			if (MinecraftSessionTopology.UNKNOWN_SERVER_PARTITION.equals(server) && duplicatesBackend(ranges, backend)) {
				continue;
			}
			long connected = split(ranges, start, end, timeline, false, measured);
			long active = split(row.getLongs(rows.column("active")), start, end, timeline, true, measured);
			long joined = row.getLong("joined");
			long ended = row.getLong("ended");
			if (connected == 0 && joined != ended) {
				continue;
			}
			PlayerVisit visit = new PlayerVisit(Instant.ofEpochMilli(Math.max(start, joined)), Instant.ofEpochMilli(Math.min(end, ended)),
				connected, measured || active > 0 ? active : null, server.isEmpty() ? null : server,
				ended > end ? "continued" : row.getString("close_reason"), row.getLong("estimated") == 1,
				row.getLong("incomplete") == 1 || joined < start || ended > end);
			(server.isEmpty() ? sessions : visits).add(visit);
		}
		ClickHouseRow summary = runner.run(PlayerActivitySql.statistics(statement.parameters(), settings)).getFirst();
		PlayerStatistics statistics = new PlayerStatistics(summary.getLong("deaths"), summary.getLong("votes"),
			summary.getLong("switches"), summary.hasValue("average_ping") ? summary.getDouble("average_ping") : null,
			summary.hasValue("peak_ping") ? summary.getDouble("peak_ping") : null, text(summary, "country"),
			text(summary, "platform"), text(summary, "protocol"), text(summary, "brand"), text(summary, "host"),
			text(summary, "cause"), text(summary, "site"), summary.getList("names").stream().map(Object::toString).sorted().toList(),
			summary.getList("vote_days").stream().map(Object::toString).toList());
		List<PlayerEvent> events = runner.run(PlayerActivitySql.recent(statement.parameters(), settings)).stream()
			.map(row -> new PlayerEvent(Instant.ofEpochMilli(row.getLong("time_ms")), row.getString("event_name"),
				text(row, "server"), text(row, "detail"))).toList();
		return new PlayerActivityResponse("ok", Instant.ofEpochMilli(start), Instant.ofEpochMilli(end),
			rows.size() > PlayerActivitySql.MAX_VISITS, sessions, visits, hours.entrySet().stream()
				.map(entry -> new PlaytimeHour(Instant.ofEpochMilli(entry.getKey()), entry.getValue().connected,
					entry.getValue().active)).toList(), statistics, events);
	}

	private static List<Range> backendCoverage(List<ClickHouseRow> history, int connectedColumn, List<String> backendStreams) {
		List<Range> coverage = new ArrayList<>();
		for (ClickHouseRow row : history) {
			if (!row.getString("partition_key").isEmpty() && backendStreams.contains(row.getString("stream_id"))) {
				long[] ranges = row.getLongs(connectedColumn);
				for (int index = 0; index < ranges.length; index += 2) {
					coverage.add(new Range(ranges[index], ranges[index + 1]));
				}
			}
		}
		return TimeRanges.normalize(coverage);
	}

	/**
	 * Proxy and backend clocks can disagree at a switch or disconnect. Require a majority of the unresolved
	 * visit's connected time to coincide with backend reports so a brief overlap at a switch keeps both stops.
	 *
	 * @param ranges original proxy intervals before clipping to the selected window
	 * @param backend normalized backend connection intervals, excluding reconnect gaps
	 * @return whether the proxy visit duplicates backend activity
	 */
	private static boolean duplicatesBackend(long[] ranges, List<Range> backend) {
		long connected = 0;
		long overlap = 0;
		for (int index = 0; index < ranges.length; index += 2) {
			long start = ranges[index];
			long end = ranges[index + 1];
			connected += end - start;
			for (Range range : backend) {
				if (range.start() >= end) {
					break;
				}
				overlap += Math.max(0, Math.min(end, range.end()) - Math.max(start, range.start()));
			}
		}
		return overlap > connected / 2;
	}

	private static String text(ClickHouseRow row, String column) {
		return row.hasValue(column) && !row.getString(column).isBlank() ? row.getString(column) : null;
	}

	private static final class Hour {
		long connected;
		Long active;
	}

	/**
	 * Split disjoint intervals at UTC hour boundaries without counting reconnect gaps.
	 *
	 * @param ranges alternating start and end milliseconds
	 * @param from inclusive lower bound
	 * @param to exclusive upper bound
	 * @param hours network totals, omitted for individual server visits
	 * @param active whether the intervals represent activity
	 * @param measured whether the stream can distinguish idle time from missing activity
	 * @return milliseconds inside the requested range
	 */
	private static long split(long[] ranges, long from, long to, Map<Long, Hour> hours, boolean active, boolean measured) {
		long total = 0;
		for (int index = 0; index < ranges.length; index += 2) {
			long cursor = Math.max(from, ranges[index]);
			long end = Math.min(to, ranges[index + 1]);
			if (cursor >= end) {
				continue;
			}
			total += end - cursor;
			while (hours != null && cursor < end) {
				long start = Math.floorDiv(cursor, 3_600_000L) * 3_600_000L;
				long next = Math.min(end, start + 3_600_000L);
				Hour hour = hours.computeIfAbsent(start, ignored -> new Hour());
				if (active) {
					hour.active = (hour.active == null ? 0 : hour.active) + next - cursor;
				} else {
					hour.connected += next - cursor;
					if (measured && hour.active == null) {
						hour.active = 0L;
					}
				}
				cursor = next;
			}
		}
		return total;
	}
}
