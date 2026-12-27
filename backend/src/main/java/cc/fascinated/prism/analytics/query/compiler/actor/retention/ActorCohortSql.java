package cc.fascinated.prism.analytics.query.compiler.actor.retention;

import com.clickhouse.client.api.query.QuerySettings;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.time.temporal.ChronoUnit;
import java.util.stream.Collectors;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionSql;

/**
 * Builds the cohort statement. A cohort is the set of actors whose first retained qualifying day falls on one UTC day.
 * For each cohort day, horizon and group the statement counts the cohort, the members active exactly {@code horizon}
 * days later, and the distinct actives of that day that stay absent for the whole horizon.
 * <p>
 * Without an acquisition dimension every cohort falls in one {@code all} group. With one, each entrant is counted once in
 * its original first-touch value, plus once in {@code all}; entrants with no entry state are {@code unattributed}, and
 * entrants whose expected entry state has not arrived are {@code incomplete}, which the caller must flag rather than
 * count.
 * <p>
 * The actors' active days are read once and sorted per actor. Every figure comes from that actor's day array: the
 * entrant, the horizons it returned on, and for each active day how many horizons pass before the next active day.
 * Those items are counted per group and folded into one map per group, from which the dense grid is expanded.
 */
public final class ActorCohortSql {

	/** Item kinds of the per-actor stream, and the base each kind adds to a cell key. */
	private static final int ENTRANT = 0;
	private static final int RETURNED = 1;
	private static final int CHURN = 2;
	private static final long KIND_STRIDE = 1_000_000_000L;
	private static final long DAY_STRIDE = 1_000L;

	/**
	 * Builds the cohort statement for a cohort plan.
	 * <p>
	 * An entrant relation narrows the actors before anything is counted, so cohorts, returns and churn all describe the
	 * same scoped population. The caller builds it for the authorized project and kind; it must select one typed
	 * {@code actor_id} column.
	 *
	 * @param plan             the cohort plan
	 * @param scan             the day bounds; cohorts run over {@code firstDay}..{@code lastDay}, outcomes are read up to
	 *                         the watermark
	 * @param entrantRelation  a subquery selecting the scoped {@code actor_id}s, or {@code null} for every actor
	 * @param settings         the read guardrails the statement runs under
	 * @return the statement, with one row per cohort day, horizon and group
	 */
	public static ActorStatement statement(ActorPlan plan, ActorScan scan, String entrantRelation,
		QuerySettings settings) {
		List<Integer> horizonList = plan.horizonDays().stream().distinct().sorted().toList();
		int horizonCount = horizonList.size();
		long cohortDays = ChronoUnit.DAYS.between(scan.firstDay(), scan.lastDay()) + 1;
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		ActorSql.bindReadFrom(parameters, scan, scan.scanFrom());
		boolean grouped = plan.acquisitionDimension() != null;
		String scope = entrantRelation == null ? "" : " WHERE actor_id IN (" + entrantRelation + ")";
		String perActor = "per_actor AS (SELECT actor_id, arraySort(groupUniqArray(toInt32(day))) AS days FROM "
			+ "(SELECT actor_id, day FROM (" + ActorSql.activeDays(plan) + ")" + scope + ") GROUP BY actor_id)";
		String actors = grouped
			? "actors AS (SELECT p.actor_id AS actor_id, p.days AS days, "
				+ "multiIf(a.has_state = 1 AND a.present = 1, 'value', a.has_state = 1, 'unknown', "
				+ "e.expected = 1, 'incomplete', 'unattributed') AS raw_state, if(a.present = 1, a.value, '') AS raw_value "
				+ "FROM per_actor AS p LEFT JOIN (" + ActorAcquisitionSql.relation(plan.acquisitionDimension()) + ") AS a "
				+ "ON a.actor_id = p.actor_id LEFT JOIN (" + ActorAcquisitionSql.entryExpected(plan.firstActivityNames()) + ") AS e "
				+ "ON e.actor_id = p.actor_id)"
			: "actors AS (SELECT actor_id, days, '' AS raw_state, '' AS raw_value FROM per_actor)";
		String fromDay = "toInt32({fromDay:Date})";
		String inWindow = "days[1] >= " + fromDay + " AND days[1] <= toInt32({lastDay:Date})";
		String firstIndex = "toInt32(days[1] - " + fromDay + ")";
		List<String> itemParts = new ArrayList<>();
		itemParts.add("if(" + inWindow + ", [(toUInt8(" + ENTRANT + "), " + firstIndex + ", toInt32(0))], [])");
		for (int index = 0; index < horizonCount; index++) {
			itemParts.add("if(" + inWindow + " AND has(days, toInt32(days[1] + " + horizonList.get(index) + ")), [(toUInt8("
				+ RETURNED + "), " + firstIndex + ", toInt32(" + index + "))], [])");
		}
		String churnedHorizons = horizonList.stream().map((horizon) -> "(next_day - day > " + horizon + ")")
			.collect(Collectors.joining(" + "));
		itemParts.add("arrayFilter(item -> item.2 >= 0 AND item.2 < " + cohortDays + ", arrayMap((day, next_day) -> "
			+ "(toUInt8(" + CHURN + "), toInt32(day - " + fromDay + "), toInt32(" + churnedHorizons + ")), days, "
			+ "arrayPushBack(arrayPopFront(days), toInt32(1000000))))");
		String flat = "flat AS (SELECT item.1 AS kind, item.2 AS day_index, item.3 AS extra, "
			+ "if(item.1 = " + CHURN + ", '', raw_state) AS item_state, if(item.1 = " + CHURN + ", '', raw_value) "
			+ "AS item_value FROM (SELECT arrayJoin(arrayConcat(" + String.join(", ", itemParts)
			+ ")) AS item, raw_state, raw_value FROM actors))";
		String counted = "counted AS (SELECT kind, day_index, extra, item_state, item_value, toInt64(count()) AS n "
			+ "FROM flat GROUP BY kind, day_index, extra, item_state, item_value)";
		String groupedItems = grouped
			? "totalled AS (SELECT *, sumIf(n, kind = " + ENTRANT + ") OVER (PARTITION BY item_state, item_value) "
				+ "AS entrant_total FROM counted), "
				+ "ranked AS (SELECT *, dense_rank() OVER (PARTITION BY item_state = 'value' "
				+ "ORDER BY entrant_total DESC, item_value ASC) AS value_rank FROM totalled), "
				+ "grouped_items AS (SELECT kind, day_index, extra, n, "
				+ "multiIf(item_state != 'value', item_state, value_rank <= " + ActorAcquisitionSql.MAX_VALUE_GROUPS
				+ ", 'value', 'other') AS group_state, if(item_state = 'value' AND value_rank <= "
				+ ActorAcquisitionSql.MAX_VALUE_GROUPS + ", item_value, '') AS group_value FROM ranked), "
				+ "placed AS (SELECT kind, day_index, extra, n, placement.1 AS group_state, placement.2 AS group_value FROM ("
				+ "SELECT kind, day_index, extra, n, arrayJoin(multiIf(kind = " + CHURN + ", [('" + ActorSql.ALL_GROUP + "', '')], "
				+ "group_state = 'incomplete', [(group_state, group_value)], "
				+ "[(group_state, group_value), ('" + ActorSql.ALL_GROUP + "', '')])) AS placement FROM grouped_items))"
			: "placed AS (SELECT kind, day_index, extra, n, '" + ActorSql.ALL_GROUP + "' AS group_state, '' AS group_value "
				+ "FROM counted)";
		String groupColumns = grouped ? "group_state, group_value" : "'" + ActorSql.ALL_GROUP + "' AS group_state, '' AS group_value";
		String cells = "cells AS (SELECT " + groupColumns + ", sumIf(n, kind = " + ENTRANT + ") AS entrant_rows, "
			+ "sumMap(mapFromArrays(cell_keys, cell_values)) AS cell_map FROM (SELECT group_state, group_value, kind, n, "
			+ "if(kind = " + CHURN + ", arrayConcat(arrayMap(index -> toInt64(" + CHURN * KIND_STRIDE + " + day_index * "
			+ DAY_STRIDE + " + index), range(" + horizonCount + ")), arrayMap(index -> toInt64(" + (CHURN + 1) * KIND_STRIDE
			+ " + day_index * " + DAY_STRIDE + " + index), range(toUInt16(extra)))), "
			+ "[toInt64(kind * " + KIND_STRIDE + " + day_index * " + DAY_STRIDE + " + extra)]) AS cell_keys, "
			+ "if(kind = " + CHURN + ", arrayConcat(arrayWithConstant(" + horizonCount + ", n), "
			+ "arrayWithConstant(toUInt16(extra), n)), [n]) AS cell_values FROM placed) "
			+ (grouped ? "GROUP BY group_state, group_value HAVING entrant_rows > 0" : "") + ")";
		String horizonLiterals = horizonList.stream().map(String::valueOf).collect(Collectors.joining(", "));
		String sql = "WITH " + perActor + ", " + actors + ", " + flat + ", " + counted + ", " + groupedItems + ", " + cells
			+ " SELECT {fromDay:Date} + intDiv(position, " + horizonCount + ") AS cohort_day, "
			+ "toUInt16([" + horizonLiterals + "][position % " + horizonCount + " + 1]) AS horizon, "
			+ "group_state, group_value, "
			+ "cell_map[toInt64(" + ENTRANT * KIND_STRIDE + " + intDiv(position, " + horizonCount + ") * " + DAY_STRIDE
			+ ")] AS entrants, "
			+ "cell_map[toInt64(" + RETURNED * KIND_STRIDE + " + intDiv(position, " + horizonCount + ") * " + DAY_STRIDE
			+ " + position % " + horizonCount + ")] AS returned_actors, "
			+ "cell_map[toInt64(" + CHURN * KIND_STRIDE + " + intDiv(position, " + horizonCount + ") * " + DAY_STRIDE
			+ " + position % " + horizonCount + ")] AS baseline, "
			+ "cell_map[toInt64(" + (CHURN + 1) * KIND_STRIDE + " + intDiv(position, " + horizonCount + ") * " + DAY_STRIDE
			+ " + position % " + horizonCount + ")] AS churned "
			+ "FROM cells ARRAY JOIN range(toUInt32(" + cohortDays * horizonCount + ")) AS position "
			+ "ORDER BY cohort_day, horizon, group_state, group_value";
		return new ActorStatement("cohorts", sql, Map.copyOf(parameters), settings);
	}
}
