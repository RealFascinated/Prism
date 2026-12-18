package cc.fascinated.prism.analytics.actor.service.maintenance;

import cc.fascinated.prism.analytics.actor.model.ActorBackfillTarget;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Fills {@code actor_day} with the history that predates its materialized view, one bounded unit per project, kind and
 * month. A unit is idempotent: it regroups the same raw keys, and the extrema merge to the same values, so a unit that
 * failed part way can run again from the start. Progress is recorded per month in {@code actor_day_backfill_progress}.
 * <p>
 * The unit's filter matches {@code actor_day_mv}: nonempty actor IDs, active activity names and days still inside the
 * retention, so expired history is never written.
 */
@Service
public class ActorDayBackfillService {

	/**
	 * Names that the activity gate keeps: a named event whose newest revision is active, or every event when the kind
	 * counts them all. Kept identical to the view's filter in {@code V53__actor_day_mv.sql}.
	 */
	private static final String ACTIVE_NAMES = "SELECT project_id, actor_kind, event_name FROM actor_activity_names "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "GROUP BY project_id, actor_kind, event_name HAVING argMax(active, revision) = 1";
	private static final String ACTIVE_FILTER = "((project_id, actor_kind, event_name) IN (" + ACTIVE_NAMES + ") "
		+ "OR (project_id, actor_kind, '') IN (" + ACTIVE_NAMES + "))";

	private static final String UNIT_QUERY = "INSERT INTO actor_day "
		+ "SELECT project_id, actor_kind, toDate(timestamp, 'UTC') AS day, event_name, actor_id, "
		+ "min(timestamp), max(timestamp), max(retention_days) FROM events "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND toYYYYMM(timestamp, 'UTC') = {month:UInt32} AND actor_id != '' "
		+ "AND toDate(timestamp, 'UTC') + toIntervalDay(retention_days) > {today:Date} AND " + ACTIVE_FILTER + " "
		+ "GROUP BY project_id, actor_kind, day, event_name, actor_id";
	private static final String RECORD_COMPLETE = "INSERT INTO actor_day_backfill_progress "
		+ "(project_id, actor_kind, month, state) SELECT {projectId:UUID}, {actorKind:String}, {month:UInt32}, 'complete'";
	private static final String COMPLETE_MONTHS = "SELECT month FROM actor_day_backfill_progress "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "GROUP BY month HAVING argMax(state, updated_at) = 'complete'";
	private static final String ALL_COMPLETE_MONTHS = "SELECT project_id, actor_kind, month "
		+ "FROM actor_day_backfill_progress "
		+ "GROUP BY project_id, actor_kind, month HAVING argMax(state, updated_at) = 'complete'";

	private final Client client;

	/**
	 * Creates the service.
	 *
	 * @param client the default ClickHouse client
	 */
	public ActorDayBackfillService(Client client) {
		this.client = client;
	}

	/**
	 * Runs the oldest unit still missing, for the first target that has one. Each call does one unit, so a single run
	 * stays short; the caller runs it again until it returns {@code false}.
	 *
	 * @param targets the enabled kinds to backfill, in the order they should be served
	 * @param today the UTC day the retention is measured from
	 * @return {@code true} when a unit ran, {@code false} when every target is complete
	 * @throws RuntimeException when the unit fails; the progress row is not written, so the same unit runs next time
	 */
	public boolean runNextUnit(List<ActorBackfillTarget> targets, LocalDate today) {
		if (targets.isEmpty()) {
			return false;
		}
		Map<KindKey, Set<YearMonth>> completeByKind = allCompletedMonths();
		for (ActorBackfillTarget target : targets) {
			Set<YearMonth> completeMonths = completeByKind.getOrDefault(new KindKey(target.projectId(), target.kind()),
				Set.of());
			for (YearMonth month : retainedMonths(target.retentionDays(), today)) {
				if (!completeMonths.contains(month)) {
					backfillUnit(target.projectId(), target.kind(), month, today);
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Tells whether every month the retention still covers is backfilled for a kind. Readers of {@code actor_day} must
	 * treat the kind as building until this is true, never read a partial count as the answer.
	 *
	 * @param projectId the project
	 * @param kind the actor kind
	 * @param retentionDays the project's retention
	 * @param today the UTC day the retention is measured from
	 * @return {@code true} when no retained month is still missing
	 */
	public boolean isBackfilled(UUID projectId, String kind, int retentionDays, LocalDate today) {
		return completedMonths(projectId, kind).containsAll(retainedMonths(retentionDays, today));
	}

	/**
	 * Writes one month of one kind's retained history into {@code actor_day} and records the month as complete. Safe to
	 * repeat: rerunning a month adds rows that merge into the same extrema.
	 *
	 * @param projectId the project
	 * @param kind the actor kind
	 * @param month the calendar month in UTC
	 * @param today the UTC day the retention is measured from; days whose retention ended before it are not written
	 */
	public void backfillUnit(UUID projectId, String kind, YearMonth month, LocalDate today) {
		Map<String, Object> parameters = Map.of("projectId", projectId.toString(), "actorKind", kind,
			"month", month.getYear() * 100 + month.getMonthValue(), "today", today.toString());
		client.execute(UNIT_QUERY, parameters).join();
		client.execute(RECORD_COMPLETE, parameters).join();
	}

	private Set<YearMonth> completedMonths(UUID projectId, String kind) {
		Set<YearMonth> months = new HashSet<>();
		List<GenericRecord> records = client.queryAll(COMPLETE_MONTHS,
			Map.of("projectId", projectId.toString(), "actorKind", kind));
		for (GenericRecord record : records) {
			int yearMonth = record.getInteger("month");
			months.add(YearMonth.of(yearMonth / 100, yearMonth % 100));
		}
		return months;
	}

	private Map<KindKey, Set<YearMonth>> allCompletedMonths() {
		Map<KindKey, Set<YearMonth>> months = new HashMap<>();
		for (GenericRecord record : client.queryAll(ALL_COMPLETE_MONTHS)) {
			KindKey key = new KindKey(record.getUUID("project_id"), record.getString("actor_kind"));
			int yearMonth = record.getInteger("month");
			months.computeIfAbsent(key, (ignored) -> new HashSet<>())
				.add(YearMonth.of(yearMonth / 100, yearMonth % 100));
		}
		return months;
	}

	private record KindKey(UUID projectId, String actorKind) {
	}

	/**
	 * Lists the months from the one holding the oldest retained day through the current month, oldest first.
	 *
	 * @param retentionDays the retention in days
	 * @param today the UTC day the retention is measured from
	 * @return the retained months
	 */
	static List<YearMonth> retainedMonths(int retentionDays, LocalDate today) {
		List<YearMonth> months = new ArrayList<>();
		YearMonth last = YearMonth.from(today);
		for (YearMonth month = YearMonth.from(today.minusDays(retentionDays)); !month.isAfter(last);
			month = month.plusMonths(1)) {
			months.add(month);
		}
		return months;
	}
}
