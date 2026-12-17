package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import com.clickhouse.client.api.query.QuerySettings;
import cc.fascinated.prism.common.time.UtcDays;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds the presence statements. Network presence reads actor-scope sessions and raw events; a partition reads that
 * partition's session rows, which already hold the per-visit precedence. Every series is built the same way: connected
 * ranges are coalesced per actor, turned into start and end deltas that cancel at equal instants, and swept into levels.
 * CCU, PCU, peaks and the current count all read those levels, so they agree by construction.
 */
public final class ActorPresenceSql {

	/** Start of the day-part of the request: the first UTC day that is covered in full. */
	private static final String FULL_FROM = "fullFrom";

	/**
	 * Builds the retained reach and first-observation counts. Network reach is exact per day: whole days come from the
	 * complete membership, and the partial first and last days come from raw events inside the requested range. A
	 * partition reads its session ranges across all retained history, since a visit has no day grain.
	 *
	 * @param plan     the presence plan
	 * @param scan     the day bounds and snapshot
	 * @param settings the read guardrails
	 * @return the statement, with one row: {@code reach} and {@code first_observed}
	 */
	public static ActorStatement reach(ActorPresencePlan plan, ActorScan scan, QuerySettings settings) {
		String sql;
		if (plan.partitionScope()) {
			sql = "WITH " + sessionRanges(plan, scan, null) + " "
				+ "SELECT (SELECT uniqExactIf(actor_id, range_start < {toMs:Int64} AND range_end > {fromMs:Int64}) FROM ranges) "
				+ "AS reach, (SELECT countIf(first_ms >= {fromMs:Int64} AND first_ms < {toMs:Int64}) "
				+ "FROM (SELECT actor_id, min(range_start) AS first_ms FROM ranges GROUP BY actor_id)) AS first_observed";
		} else {
			sql = "WITH " + networkMembers(plan, scan) + ", "
				+ "firsts AS (SELECT actor_id, min(observed_first_ms) AS first_ms FROM actor_rows GROUP BY actor_id) "
				+ "SELECT (SELECT uniqExact(actor_id) FROM reached) AS reach, "
				+ "(SELECT countIf(first_ms >= {fromMs:Int64} AND first_ms < {toMs:Int64}) FROM firsts) AS first_observed";
		}
		return new ActorStatement("reach", sql, parameters(plan, scan), settings);
	}

	/**
	 * Ranks the series by their highest level over the retained range, so a grouped query keeps the busiest servers.
	 *
	 * @param plan     the presence plan
	 * @param scan     the day bounds and snapshot
	 * @param settings the read guardrails
	 * @return the statement, with one row per series, highest peak first
	 */
	public static ActorStatement seriesRanking(ActorPresencePlan plan, ActorScan scan, QuerySettings settings) {
		String sql = "WITH " + levels(plan, scan, null) + " "
			+ "SELECT series, max(level) AS peak FROM levels GROUP BY series ORDER BY peak DESC, series";
		return new ActorStatement("series_ranking", sql, parameters(plan, scan), settings);
	}

	/**
	 * Builds the per-bucket series: the level at each bucket start and the highest level inside the bucket with the
	 * earliest instant that reached it. Buckets are the plan's aligned window.
	 *
	 * @param plan     the presence plan
	 * @param scan     the day bounds and snapshot
	 * @param keep     the series to keep, or {@code null} for every series of the scope
	 * @param settings the read guardrails
	 * @return the statement, with one row per series and bucket: {@code series}, {@code bucket}, {@code ccu}, {@code pcu},
	 *         {@code peak_at}
	 */
	public static ActorStatement seriesBuckets(ActorPresencePlan plan, ActorScan scan, List<String> keep,
		QuerySettings settings) {
		String sql = "WITH " + levels(plan, scan, keep) + ", "
			+ "grid AS (SELECT s.series AS series, toInt64(n.number) AS bucket, "
			+ "{bucketFromMs:Int64} + toInt64(n.number) * {bucketWidthMs:Int64} AS ts "
			+ "FROM (SELECT DISTINCT series FROM points) AS s CROSS JOIN numbers(" + plan.bucketCount() + ") AS n), "
			+ "ccu AS (SELECT g.series AS series, g.bucket AS bucket, g.ts AS ts, ifNull(l.level, 0) AS level "
			+ "FROM grid AS g ASOF LEFT JOIN levels AS l ON g.series = l.series AND g.ts >= l.ts), "
			+ "cand AS (SELECT series, bucket, ts, level FROM ccu UNION ALL "
			+ "SELECT series, intDiv(ts - {bucketFromMs:Int64}, {bucketWidthMs:Int64}) AS bucket, ts, level FROM levels "
			+ "WHERE ts >= {bucketFromMs:Int64} AND ts < {windowEndMs:Int64}), "
			+ "buckets AS (SELECT series, bucket, max(level) AS pcu, minIf(ts, level = bucket_max) AS peak_at "
			+ "FROM (SELECT series, bucket, ts, level, max(level) OVER (PARTITION BY series, bucket) AS bucket_max FROM cand) "
			+ "GROUP BY series, bucket) "
			+ "SELECT c.series AS series, c.bucket AS bucket, c.level AS ccu, b.pcu AS pcu, b.peak_at AS peak_at "
			+ "FROM ccu AS c INNER JOIN buckets AS b ON c.series = b.series AND c.bucket = b.bucket";
		return new ActorStatement("series_buckets", sql, parameters(plan, scan), settings);
	}

	/**
	 * Builds the exact peak over the selected range. The range starts with the level at its first millisecond, so a
	 * presence that began earlier still counts, and ends at the selected end or the as-of instant, whichever is first.
	 *
	 * @param plan     the presence plan
	 * @param scan     the day bounds and snapshot
	 * @param keep     the series to keep, or {@code null} for every series of the scope
	 * @param settings the read guardrails
	 * @return the statement, with one row per series: {@code series}, {@code peak}, {@code peak_at}
	 */
	public static ActorStatement seriesExact(ActorPresencePlan plan, ActorScan scan, List<String> keep,
		QuerySettings settings) {
		String sql = "WITH " + levels(plan, scan, keep) + ", "
			+ "exact_carry AS (SELECT g.series AS series, g.ts AS ts, ifNull(l.level, 0) AS level "
			+ "FROM (SELECT series, toInt64({fromMs:Int64}) AS ts FROM (SELECT DISTINCT series FROM points)) AS g "
			+ "ASOF LEFT JOIN levels AS l ON g.series = l.series AND g.ts >= l.ts), "
			+ "exact_cand AS (SELECT series, ts, level FROM exact_carry UNION ALL "
			+ "SELECT series, ts, level FROM levels WHERE ts >= {fromMs:Int64} AND ts < {toEffMs:Int64}), "
			+ "exact AS (SELECT series, max(level) AS peak, minIf(ts, level = exact_max) AS peak_at "
			+ "FROM (SELECT series, ts, level, max(level) OVER (PARTITION BY series) AS exact_max FROM exact_cand) "
			+ "GROUP BY series) "
			+ "SELECT series, peak, peak_at FROM exact";
		return new ActorStatement("series_exact", sql, parameters(plan, scan), settings);
	}

	/**
	 * Builds the count present at the last covered millisecond before the as-of instant. It does not depend on the
	 * selected end, so a chart that ends earlier still reports the current count.
	 *
	 * @param plan     the presence plan
	 * @param scan     the day bounds and snapshot
	 * @param keep     the series to keep, or {@code null} for every series of the scope
	 * @param settings the read guardrails
	 * @return the statement, with one row per series: {@code series}, {@code current_count}
	 */
	public static ActorStatement seriesCurrent(ActorPresencePlan plan, ActorScan scan, List<String> keep,
		QuerySettings settings) {
		String sql = "WITH " + levels(plan, scan, keep) + " "
			+ "SELECT series, sum(net) AS current_count FROM points WHERE ts < {horizonMs:Int64} GROUP BY series";
		return new ActorStatement("series_current", sql, parameters(plan, scan), settings);
	}

	/**
	 * Builds the acquisition groups of the scoped actor set: the first-touch value of each actor, counted once, with an
	 * actor who has no value grouped as absent. Incomplete entries are left out and counted by {@link #acquisitionTotals}.
	 *
	 * @param plan     the presence plan, which names the dimension and the group limit
	 * @param scan     the day bounds and snapshot
	 * @param settings the read guardrails
	 * @return the statement, with at most {@code limit} rows: {@code kind}, {@code label}, {@code n}
	 */
	public static ActorStatement acquisitionGroups(ActorPresencePlan plan, ActorScan scan, QuerySettings settings) {
		String sql = "WITH " + acquisitionMembers(plan, scan) + " "
			+ "SELECT kind, label, count() AS n FROM (" + acquisitionRows(plan, scan) + ") "
			+ "WHERE kind != 'incomplete' GROUP BY kind, label ORDER BY n DESC, label ASC LIMIT " + plan.limit();
		return new ActorStatement("acquisition_groups", sql, parameters(plan, scan), settings);
	}

	/**
	 * Builds the totals of the scoped actor set, before any grouping: every member and the incomplete ones.
	 *
	 * @param plan     the presence plan
	 * @param scan     the day bounds and snapshot
	 * @param settings the read guardrails
	 * @return the statement, with one row: {@code total}, {@code incomplete}
	 */
	public static ActorStatement acquisitionTotals(ActorPresencePlan plan, ActorScan scan, QuerySettings settings) {
		String sql = "WITH " + acquisitionMembers(plan, scan) + " "
			+ "SELECT count() AS total, countIf(kind = 'incomplete') AS incomplete FROM (" + acquisitionRows(plan, scan) + ")";
		return new ActorStatement("acquisition_totals", sql, parameters(plan, scan), settings);
	}

	/**
	 * Builds the actors of the scoped set. A windowed set keeps only actors active in the requested range, judged by the
	 * same rule as reach; the retained set keeps every actor the scope has in history.
	 */
	private static String acquisitionMembers(ActorPresencePlan plan, ActorScan scan) {
		if (plan.partitionScope()) {
			String members = plan.windowMembership()
				? "SELECT DISTINCT actor_id FROM ranges WHERE range_start < {toMs:Int64} AND range_end > {fromMs:Int64}"
				: "SELECT DISTINCT actor_id FROM ranges";
			return sessionRanges(plan, scan, null) + ", members AS (" + members + ")";
		}
		String members = plan.windowMembership() ? "SELECT actor_id FROM reached" : "SELECT DISTINCT actor_id FROM actor_rows";
		return networkMembers(plan, scan) + ", members AS (" + members + ")";
	}

	/**
	 * Joins each member once to its first-touch value and its entry state. The kind is {@code value} for a present
	 * value, {@code absent} when the entry has no value or was never observed, and {@code incomplete} when the entry is
	 * expected but its first-touch state has not arrived.
	 */
	private static String acquisitionRows(ActorPresencePlan plan, ActorScan scan) {
		return "SELECT multiIf(a.has_state = 1 AND a.present = 1, 'value', a.has_state = 1, 'absent', "
			+ "e.expected = 1, 'incomplete', 'absent') AS kind, "
			+ "if(a.has_state = 1 AND a.present = 1, a.value, '') AS label "
			+ "FROM members AS m "
			+ "LEFT JOIN (" + ActorAcquisitionSql.relation(plan.acquisitionDimension(), scan) + ") AS a "
			+ "ON m.actor_id = a.actor_id "
			+ "LEFT JOIN (" + ActorAcquisitionSql.entryExpected(plan.firstActivityNames()) + ") AS e "
			+ "ON m.actor_id = e.actor_id";
	}

	/**
	 * Builds the network's retained actor rows and the sets of actors active in the requested range. Whole UTC days come
	 * from the complete membership; the partial first and last days come from raw events inside the exact range.
	 */
	private static String networkMembers(ActorPresencePlan plan, ActorScan scan) {
		List<String> partialDays = partialDays(plan);
		String partial = partialDays.isEmpty()
			? "SELECT '' AS actor_id WHERE 0"
			: "SELECT DISTINCT actor_id FROM events WHERE project_id = {projectId:UUID} "
				+ "AND actor_kind = {actorKind:String} AND actor_id != '' "
				+ "AND timestamp >= fromUnixTimestamp64Milli({fromMs:Int64}) "
				+ "AND timestamp < fromUnixTimestamp64Milli({toMs:Int64}) "
				+ "AND toDate(timestamp, 'UTC') IN (" + partialDays.stream()
					.map((day) -> "toDate(" + ClickHouseSql.literal(day) + ")").collect(Collectors.joining(", ")) + ") "
				+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})"
				+ ActorSql.nameFilter(plan.qualifyingNames(), "event_name");
		return "actor_rows AS (" + ActorSql.membership(plan.qualifyingNames(), null, null, List.of(), null, scan) + "), "
			+ "full_actors AS (SELECT DISTINCT actor_id FROM actor_rows "
			+ "WHERE day >= {" + FULL_FROM + ":Date} AND day < {fullTo:Date}), "
			+ "partial_actors AS (" + partial + "), "
			+ "reached AS (SELECT actor_id FROM full_actors UNION DISTINCT SELECT actor_id FROM partial_actors)";
	}

	/**
	 * Builds the connected ranges of the scope: the newest visible version of every session, clipped to the as-of instant.
	 * A network reads actor rows; a partition reads its own rows, filtered to one partition when one is selected.
	 *
	 * @param keep the series to keep, or {@code null} for every series
	 */
	private static String sessionRanges(ActorPresencePlan plan, ActorScan scan, List<String> keep) {
		String scope = plan.partitionScope() ? "'partition'" : "'actor'";
		String partitionFilter = plan.partitionValue() == null ? "" : " AND partition_key = {partitionValue:String}";
		String seriesFilter = keep == null ? "" : " AND partition_key IN (" + literals(keep) + ")";
		String series = plan.partitionScope() ? "partition_key" : "''";
		return "versions AS (SELECT actor_id, partition_key, superseded, connected_ranges FROM actor_sessions "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
			+ "AND publish_revision <= {revision:UInt64} AND toString(scope) = " + scope + partitionFilter + " "
			+ "AND started_at >= fromUnixTimestamp64Milli({scanFromMs:Int64}) "
			+ "AND started_at < fromUnixTimestamp64Milli({horizonMs:Int64}) "
			+ "ORDER BY publish_revision DESC LIMIT 1 BY actor_id, partition_key, started_at), "
			+ "visible AS (SELECT * FROM versions WHERE superseded = 0), "
			+ "ranges AS (SELECT actor_id, " + series + " AS series, toInt64(tupleElement(r, 1)) AS range_start, "
			+ "least(toInt64(tupleElement(r, 2)), {horizonMs:Int64}) AS range_end "
			+ "FROM visible ARRAY JOIN connected_ranges AS r "
			+ "WHERE toInt64(tupleElement(r, 1)) < {horizonMs:Int64} "
			+ "AND toInt64(tupleElement(r, 2)) > toInt64(tupleElement(r, 1))" + seriesFilter + ")";
	}

	/**
	 * Builds the level of every series at every change. Ranges of one actor are merged first, so overlapping or adjacent
	 * ranges never count twice; a range that ends where another starts cancels in the same delta.
	 */
	private static String levels(ActorPresencePlan plan, ActorScan scan, List<String> keep) {
		return sessionRanges(plan, scan, keep) + ", "
			+ "ordered AS (SELECT series, actor_id, range_start, range_end, "
			+ "count() OVER (PARTITION BY series, actor_id ORDER BY range_start, range_end "
			+ "ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING) AS prior_count, "
			+ "max(range_end) OVER (PARTITION BY series, actor_id ORDER BY range_start, range_end "
			+ "ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING) AS prior_end FROM ranges), "
			+ "runs AS (SELECT series, actor_id, range_start, range_end, "
			+ "sum(if(prior_count = 0 OR range_start > prior_end, 1, 0)) OVER (PARTITION BY series, actor_id "
			+ "ORDER BY range_start, range_end ROWS UNBOUNDED PRECEDING) AS run_id FROM ordered), "
			+ "merged AS (SELECT series, min(range_start) AS merged_start, max(range_end) AS merged_end "
			+ "FROM runs GROUP BY series, actor_id, run_id), "
			+ "points AS (SELECT series, ts, sum(net) AS net FROM ("
			+ "SELECT series, merged_start AS ts, toInt64(1) AS net FROM merged "
			+ "UNION ALL SELECT series, merged_end AS ts, toInt64(-1) AS net FROM merged) GROUP BY series, ts), "
			+ "levels AS (SELECT series, ts, sum(net) OVER (PARTITION BY series ORDER BY ts "
			+ "ROWS UNBOUNDED PRECEDING) AS level FROM points)";
	}

	/**
	 * Binds every named parameter a presence statement uses. Instants are epoch milliseconds, days are {@code Date}
	 * strings, and the as-of instant is both the watermark and the horizon.
	 *
	 * @return the parameters, unmodifiable
	 */
	static Map<String, Object> parameters(ActorPresencePlan plan, ActorScan scan) {
		Map<String, Object> parameters = new HashMap<>();
		long horizonMillis = scan.receiptUntil().toEpochMilli();
		long fromMillis = plan.from().toEpochMilli();
		long toMillis = plan.to().toEpochMilli();
		long bucketEnd = plan.bucketFromMillis() + (long) plan.bucketCount() * plan.bucketWidthMillis();
		LocalDate fromDay = LocalDate.ofInstant(plan.from(), ZoneOffset.UTC);
		LocalDate toDay = LocalDate.ofInstant(plan.to(), ZoneOffset.UTC);
		LocalDate fullFrom = plan.from().equals(UtcDays.startOfDay(fromDay)) ? fromDay : fromDay.plusDays(1);
		parameters.put("projectId", plan.projectId().toString());
		parameters.put("actorKind", plan.kind());
		parameters.put("revision", scan.publishedRevision());
		parameters.put("rulesRevision", scan.publishedRulesRevision());
		parameters.put("scanFrom", scan.scanFrom().toString());
		parameters.put("completeEnd", scan.completeEnd().toString());
		parameters.put("scanFromMs", ActorSql.dayStartMillis(scan.scanFrom()));
		parameters.put("completeEndMs", ActorSql.dayStartMillis(scan.completeEnd()));
		parameters.put("relationEndMs", ActorSql.dayStartMillis(scan.relationEnd()));
		parameters.put("receiptMs", horizonMillis);
		parameters.put("horizonMs", horizonMillis);
		parameters.put("reportToMs", horizonMillis);
		parameters.put("fromMs", fromMillis);
		parameters.put("toMs", toMillis);
		parameters.put("toEffMs", Math.min(toMillis, horizonMillis));
		parameters.put("bucketFromMs", plan.bucketFromMillis());
		parameters.put("bucketWidthMs", plan.bucketWidthMillis());
		parameters.put("windowEndMs", bucketEnd);
		parameters.put(FULL_FROM, fullFrom.toString());
		parameters.put("fullTo", toDay.toString());
		if (plan.partitionValue() != null) {
			parameters.put("partitionValue", plan.partitionValue());
		}
		if (plan.acquisitionDimension() != null) {
			parameters.put("acquisitionDimension", plan.acquisitionDimension());
		}
		return Map.copyOf(parameters);
	}

	/**
	 * @return the UTC days that the requested range covers only in part: the first day when the range starts after its
	 *         midnight, and the last day when it ends after its midnight
	 */
	static List<String> partialDays(ActorPresencePlan plan) {
		List<String> days = new ArrayList<>();
		LocalDate fromDay = LocalDate.ofInstant(plan.from(), ZoneOffset.UTC);
		LocalDate toDay = LocalDate.ofInstant(plan.to(), ZoneOffset.UTC);
		if (!plan.from().equals(UtcDays.startOfDay(fromDay))) {
			days.add(fromDay.toString());
		}
		boolean toIsMidnight = plan.to().equals(UtcDays.startOfDay(toDay));
		if (!toIsMidnight && !days.contains(toDay.toString())) {
			days.add(toDay.toString());
		}
		return List.copyOf(days);
	}

	private static String literals(List<String> values) {
		return values.stream().map(ClickHouseSql::literal).collect(Collectors.joining(", "));
	}
}
