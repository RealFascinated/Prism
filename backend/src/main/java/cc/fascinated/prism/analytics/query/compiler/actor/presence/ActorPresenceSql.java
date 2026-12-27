package cc.fascinated.prism.analytics.query.compiler.actor.presence;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import com.clickhouse.client.api.query.QuerySettings;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.session.ActorSessionVersions;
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
			sql = "WITH " + sessionRanges(plan, false) + " "
				+ "SELECT toInt64(countIf(in_window = 1)) AS reach, "
				+ "toInt64(countIf(first_ms >= {fromMs:Int64} AND first_ms < {toMs:Int64})) AS first_observed "
				+ "FROM (SELECT actor_id, min(range_start) AS first_ms, "
				+ "max(toUInt8(range_start < {toMs:Int64} AND range_end > {fromMs:Int64})) AS in_window "
				+ "FROM ranges GROUP BY actor_id)";
		} else {
			sql = "WITH " + networkActivity(plan) + " "
				+ "SELECT toInt64(countIf(reached = 1)) AS reach, "
				+ "toInt64(countIf(member = 1 AND first_ms >= {fromMs:Int64} AND first_ms < {toMs:Int64})) "
				+ "AS first_observed FROM activity";
		}
		return new ActorStatement("reach", sql, parameters(plan, scan, 0), settings);
	}

	/**
	 * Builds the whole presence series in one pass over the sessions: the level at each bucket start, the highest level
	 * inside the bucket with the earliest instant that reached it, the exact peak over the selected range, and the count
	 * present at the last covered millisecond before the as-of instant. The range starts with the level at its first
	 * millisecond, so a presence that began earlier still counts, and ends at the selected end or the as-of instant,
	 * whichever is first. The current count does not depend on the selected end, so a chart that ends earlier still reports
	 * the current count.
	 * <p>
	 * A grouped series ranks the servers by their highest level over the retained range and keeps the first
	 * {@code maxGroups}. A single series reads only the sessions that can still cover the first bucket.
	 *
	 * @param plan      the presence plan
	 * @param scan      the day bounds and snapshot
	 * @param maxGroups how many servers a grouped series keeps
	 * @param settings  the read guardrails
	 * @return the statement, with one row per series and bucket and one row per series with {@code bucket} -1. Bucket rows
	 *         fill {@code ccu}, {@code pcu} and {@code peak_at}; the series row fills {@code peak}, {@code peak_time} and
	 *         {@code current_count}. A grouped series adds {@code series_rank}, from 1, and {@code total_groups}
	 */
	public static ActorStatement series(ActorPresencePlan plan, ActorScan scan, int maxGroups, QuerySettings settings) {
		boolean ranked = plan.byServer();
		String first = "row_number() OVER (PARTITION BY series ORDER BY ts ASC) AS position, "
			+ "leadInFrame(ts, 1, toInt64(" + Long.MAX_VALUE + ")) OVER (PARTITION BY series ORDER BY ts ASC "
			+ "ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING) AS next_ts";
		String peak = ranked ? ", max(level) OVER (PARTITION BY series) AS series_peak" : "";
		String sql = "WITH " + sessionRanges(plan, !ranked) + ", "
			+ presencePoints(plan)
			+ "running AS (SELECT series, ts, sum(net_change) OVER (PARTITION BY series ORDER BY ts ASC "
			+ "ROWS UNBOUNDED PRECEDING) AS level FROM points), "
			+ "levels AS (SELECT series, ts, level, " + first + peak + " FROM running), "
			+ "candidates AS (SELECT series, " + (ranked ? "series_peak, " : "")
			+ "tupleElement(candidate, 1) AS bucket, tupleElement(candidate, 2) AS candidate_ts, "
			+ "tupleElement(candidate, 3) AS candidate_level, tupleElement(candidate, 4) AS is_carry, "
			+ "tupleElement(candidate, 5) AS in_exact, tupleElement(candidate, 6) AS is_current "
			+ "FROM levels ARRAY JOIN " + candidates(plan) + " AS candidate), "
			+ "summary AS (SELECT series, " + (ranked ? "max(series_peak) AS series_peak, " : "")
			+ "if(grouping(bucket) = 1, toInt64(-1), bucket) AS bucket_index, "
			+ "maxIf(candidate_level, is_carry = 1) AS ccu, "
			+ "maxIf(candidate_level, bucket >= 0) AS pcu, "
			+ "argMaxIf(candidate_ts, tuple(candidate_level, -candidate_ts), bucket >= 0) AS peak_at, "
			+ "maxIf(candidate_level, in_exact = 1) AS peak, "
			+ "argMaxIf(candidate_ts, tuple(candidate_level, -candidate_ts), in_exact = 1) AS peak_time, "
			+ "maxIf(candidate_level, is_current = 1) AS current_count "
			+ "FROM candidates GROUP BY GROUPING SETS ((series, bucket), (series)) "
			+ "HAVING grouping(bucket) = 1 OR bucket >= 0) ";
		if (ranked) {
			sql += "SELECT series, bucket_index AS bucket, ccu, pcu, peak_at, peak, peak_time, current_count, series_rank, "
				+ "total_groups FROM (SELECT *, toInt64(dense_rank() OVER (ORDER BY series_peak DESC, series ASC)) AS series_rank, "
				+ "toInt64(uniqExact(series) OVER ()) AS total_groups FROM summary) WHERE series_rank <= {maxGroups:Int64}";
		} else {
			sql += "SELECT series, bucket_index AS bucket, ccu, pcu, peak_at, peak, peak_time, current_count FROM summary";
		}
		return new ActorStatement("series", sql, parameters(plan, scan, maxGroups), settings);
	}

	/**
	 * Actor-scope publication already removes overlaps across streams. Partition visits can still overlap for
	 * one actor, so only those need a coverage sweep before adding their changes to the server total.
	 *
	 * @param plan the requested scope
	 */
	private static String presencePoints(ActorPresencePlan plan) {
		if (!plan.partitionScope()) {
			return "points AS (SELECT series, ts, sum(delta) AS net_change FROM ranges "
				+ "ARRAY JOIN [range_start, range_end] AS ts, [toInt8(1), toInt8(-1)] AS delta GROUP BY series, ts), ";
		}
		return "bounds AS (SELECT series, actor_id, ts, delta FROM ranges "
			+ "ARRAY JOIN [range_start, range_end] AS ts, [toInt8(1), toInt8(-1)] AS delta), "
			+ "steps AS (SELECT series, ts, multiIf(delta = 1 AND covered = 1, 1, delta = -1 AND covered = 0, -1, 0) AS net "
			+ "FROM (SELECT series, ts, delta, sum(delta) OVER (PARTITION BY series, actor_id ORDER BY ts ASC, delta DESC "
			+ "ROWS UNBOUNDED PRECEDING) AS covered FROM bounds)), "
			+ "points AS (SELECT series, ts, sum(net) AS net_change FROM steps WHERE net != 0 GROUP BY series, ts), ";
	}

	/**
	 * Builds the acquisition breakdown of the scoped actor set in one pass: the first-touch value of each actor, counted
	 * once, with an actor who has no value grouped as absent. Every row also carries the total and the incomplete count of
	 * the whole set, so no second read is needed. Incomplete entries are not groups; their row sorts last and the caller
	 * skips it. Groups are ordered by count, then state, then value, so ties never reorder between runs.
	 *
	 * @param plan     the presence plan, which names the dimension and the group limit
	 * @param scan     the day bounds and snapshot
	 * @param settings the read guardrails
	 * @return the statement, with at most {@code limit + 1} rows: {@code kind}, {@code label}, {@code n}, {@code total},
	 *         {@code incomplete}; no rows when the set is empty
	 */
	public static ActorStatement acquisition(ActorPresencePlan plan, ActorScan scan, QuerySettings settings) {
		String sql = "WITH " + acquisitionMembers(plan) + " "
			+ "SELECT kind, label, n, total, incomplete FROM (SELECT kind, label, n, sum(n) OVER () AS total, "
			+ "sumIf(n, kind = 'incomplete') OVER () AS incomplete FROM ("
			+ "SELECT kind, label, toInt64(count()) AS n FROM (" + acquisitionRows(plan) + ") GROUP BY kind, label)) "
			+ "ORDER BY kind = 'incomplete' ASC, n DESC, kind ASC, label ASC LIMIT " + (plan.limit() + 1);
		return new ActorStatement("acquisition", sql, parameters(plan, scan, 0), settings);
	}

	/**
	 * Builds the actors of the scoped set. A windowed set keeps only actors active in the requested range, judged by the
	 * same rule as reach; the retained set keeps every actor the scope has in history.
	 */
	private static String acquisitionMembers(ActorPresencePlan plan) {
		if (plan.partitionScope()) {
			String members = plan.windowMembership()
				? "SELECT DISTINCT actor_id FROM ranges WHERE range_start < {toMs:Int64} AND range_end > {fromMs:Int64}"
				: "SELECT DISTINCT actor_id FROM ranges";
			return sessionRanges(plan, false) + ", members AS (" + members + ")";
		}
		String members = plan.windowMembership()
			? "SELECT actor_id FROM activity WHERE reached = 1"
			: "SELECT actor_id FROM activity WHERE member = 1";
		return networkActivity(plan) + ", members AS (" + members + ")";
	}

	/**
	 * Joins each member once to its first-touch value and its entry state. The kind is {@code value} for a present
	 * value, {@code absent} when the entry has no value or was never observed, and {@code incomplete} when the entry is
	 * expected but its first-touch state has not arrived.
	 */
	private static String acquisitionRows(ActorPresencePlan plan) {
		return "SELECT multiIf(a.has_state = 1 AND a.present = 1, 'value', a.has_state = 1, 'absent', "
			+ "e.expected = 1, 'incomplete', 'absent') AS kind, "
			+ "if(a.has_state = 1 AND a.present = 1, a.value, '') AS label "
			+ "FROM members AS m "
			+ "LEFT JOIN (" + ActorAcquisitionSql.relation(plan.acquisitionDimension()) + ") AS a "
			+ "ON m.actor_id = a.actor_id "
			+ "LEFT JOIN (" + ActorAcquisitionSql.entryExpected(plan.firstActivityNames()) + ") AS e "
			+ "ON m.actor_id = e.actor_id";
	}

	/**
	 * Builds one row per network actor from a single read of {@code actor_day} and {@code events}: its earliest observed
	 * instant, whether it has a retained observation ({@code member}) and whether it was active in the requested range
	 * ({@code reached}). Whole UTC days come from the complete membership, read as {@link ActorSql#membership} reads it; the
	 * partial first and last days come from raw events inside the exact range. Both sets of events are one scan, told apart
	 * by flags.
	 */
	private static String networkActivity(ActorPresencePlan plan) {
		String nameFilter = ActorSql.nameFilter(plan.qualifyingNames(), "event_name");
		List<String> partialDays = partialDays(plan);
		String fullDay = "day >= {" + FULL_FROM + ":Date} AND day < {fullTo:Date}";
		String memberRange = "timestamp >= fromUnixTimestamp64Milli({completeEndMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({relationEndMs:Int64})";
		String partialRange = "timestamp >= fromUnixTimestamp64Milli({fromMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({toMs:Int64}) AND toDate(timestamp, 'UTC') IN ("
			+ partialDays.stream().map((day) -> "toDate(" + ClickHouseSql.literal(day) + ")").collect(Collectors.joining(", "))
			+ ")";
		String eventRange = partialDays.isEmpty() ? memberRange : "(" + memberRange + ") OR (" + partialRange + ")";
		String partialFlag = partialDays.isEmpty() ? "toUInt8(0)" : "toUInt8(" + partialRange + ")";
		return "activity AS (SELECT actor_id, minIf(seen_ms, is_member = 1) AS first_ms, max(is_member) AS member, "
			+ "max(greatest(full, partial)) AS reached FROM ("
			+ "SELECT actor_id, toUnixTimestamp64Milli(first_at) AS seen_ms, toUInt8(1) AS is_member, "
			+ "toUInt8(" + fullDay + ") AS full, toUInt8(0) AS partial FROM actor_day "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
			+ "AND day >= {scanFrom:Date} AND day < {completeEnd:Date} AND actor_id != ''" + nameFilter + " "
			+ "UNION ALL SELECT actor_id, toUnixTimestamp64Milli(timestamp) AS seen_ms, "
			+ "toUInt8(" + memberRange + ") AS is_member, "
			+ "toUInt8((" + memberRange + ") AND toDate(timestamp, 'UTC') >= {" + FULL_FROM
			+ ":Date} AND toDate(timestamp, 'UTC') < {fullTo:Date}) AS full, " + partialFlag + " AS partial FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id != '' "
			+ "AND (" + eventRange + ") AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})" + nameFilter
			+ ") GROUP BY actor_id)";
	}

	/**
	 * Builds the connected ranges of the scope: the newest visible version of every session, clipped to the as-of instant.
	 * A network reads actor rows; a partition reads its own rows, filtered to one partition when one is selected.
	 *
	 * @param windowOnly whether to drop ranges that ended before the first bucket, which no level inside the window can see
	 * @return the CTEs {@code winners} and {@code ranges}, the latter with {@code actor_id}, {@code series},
	 *         {@code range_start} and {@code range_end}
	 */
	private static String sessionRanges(ActorPresencePlan plan, boolean windowOnly) {
		String scope = plan.partitionScope() ? "partition" : "actor";
		String partitionFilter = plan.partitionValue() == null ? "" : " AND partition_key = {partitionValue:String}";
		String series = plan.partitionScope() ? "partition_key" : "''";
		String floor = windowOnly ? " AND least(toInt64(tupleElement(r, 2)), {horizonMs:Int64}) > {windowFloorMs:Int64}" : "";
		return ActorSessionVersions.visible("winners", scope, partitionFilter, "scanFromMs", "horizonMs", List.of("connected_ranges")) + ", "
			+ "ranges AS (SELECT actor_id, " + series + " AS series, toInt64(tupleElement(r, 1)) AS range_start, "
			+ "least(toInt64(tupleElement(r, 2)), {horizonMs:Int64}) AS range_end "
			+ "FROM winners ARRAY JOIN connected_ranges AS r "
			+ "WHERE toInt64(tupleElement(r, 1)) < {horizonMs:Int64} "
			+ "AND toInt64(tupleElement(r, 2)) > toInt64(tupleElement(r, 1))" + floor + ")";
	}

	/**
	 * Expands every level change into the candidates the answer needs, so the levels are read once. A candidate is a tuple of
	 * the bucket (-1 outside the buckets), the instant, the level, and three flags: it is the level carried to a bucket start,
	 * it lies in the exact range, and it is the level at the last covered millisecond.
	 * <p>
	 * A level holds from its instant to the next change, so it is carried to every bucket start in that span; the first
	 * change also carries level 0 back to the buckets before it and to the start of the exact range.
	 */
	private static String candidates(ActorPresencePlan plan) {
		String origin = "{bucketFromMs:Int64}";
		String width = "{bucketWidthMs:Int64}";
		String empty = "[]";
		String inBuckets = "ts >= " + origin + " AND ts < {windowEndMs:Int64}";
		String inExact = "ts >= {fromMs:Int64} AND ts < {toEffMs:Int64}";
		String isCurrent = "ts < {horizonMs:Int64} AND next_ts >= {horizonMs:Int64}";
		String change = "if(" + inBuckets + " OR " + inExact + " OR " + isCurrent + ", [(if(" + inBuckets + ", intDiv(ts - " + origin
			+ ", " + width + "), toInt64(-1)), ts, level, toUInt8(0), toUInt8(" + inExact + "), toUInt8(" + isCurrent + "))], "
			+ empty + ")";
		String carry = "arrayMap(bucket -> (toInt64(bucket), " + origin + " + toInt64(bucket) * " + width
			+ ", level, toUInt8(1), toUInt8(0), toUInt8(0)), range(" + bucketIndex("ts", 0) + ", "
			+ bucketIndex("least(next_ts, {windowEndMs:Int64})", plan.bucketCount()) + "))";
		String before = "if(position = 1, arrayMap(bucket -> (toInt64(bucket), " + origin + " + toInt64(bucket) * " + width
			+ ", toInt64(0), toUInt8(1), toUInt8(0), toUInt8(0)), range(toUInt64(0), "
			+ bucketIndex("ts", plan.bucketCount()) + ")), " + empty + ")";
		String exactStart = "if(position = 1 AND {fromMs:Int64} < ts, [(toInt64(-1), {fromMs:Int64}, toInt64(0), toUInt8(0), "
			+ "toUInt8(1), toUInt8(0))], if(ts <= {fromMs:Int64} AND {fromMs:Int64} < next_ts, [(toInt64(-1), {fromMs:Int64}, "
			+ "level, toUInt8(0), toUInt8(1), toUInt8(0))], " + empty + "))";
		return "arrayConcat(" + change + ", " + carry + ", " + before + ", " + exactStart + ")";
	}

	/**
	 * @return the index of the first bucket that starts at or after the instant, as an unsigned value within {@code 0} and
	 *         {@code limit}; with a limit of 0 only the lower clamp applies
	 */
	private static String bucketIndex(String instant, int limit) {
		String index = "intDiv(" + instant + " - {bucketFromMs:Int64} + {bucketWidthMs:Int64} - 1, {bucketWidthMs:Int64})";
		return limit == 0 ? "toUInt64(greatest(0, " + index + "))" : "toUInt64(greatest(0, least(" + limit + ", " + index + ")))";
	}

	/**
	 * Binds every named parameter a presence statement uses. Instants are epoch milliseconds, days are {@code Date}
	 * strings, and the as-of instant is both the watermark and the horizon.
	 *
	 * @return the parameters, unmodifiable
	 */
	static Map<String, Object> parameters(ActorPresencePlan plan, ActorScan scan, int maxGroups) {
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
		parameters.put("windowFloorMs", Math.min(plan.bucketFromMillis(), horizonMillis - 1));
		parameters.put("maxGroups", maxGroups);
		parameters.put(FULL_FROM, fullFrom.toString());
		parameters.put("fullTo", toDay.toString());
		if (plan.partitionValue() != null) {
			parameters.put("partitionValue", plan.partitionValue());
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
}
