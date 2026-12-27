package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.query.dto.retention.RetentionRankingRow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Orders acquisition groups by day 7 return. A group needs {@link #SAMPLE_FLOOR} players before its settled return is
 * ranked, and missing-value groups are listed after every named group and never ranked.
 */
final class RetentionRanking {

	/** The fewest players a group needs before its return rate is ranked against the others. */
	static final int SAMPLE_FLOOR = 20;

	/** The wire names of the ranking statuses. */
	static final String RANKED = "ranked";
	static final String TOO_FEW = "too_few";
	static final String PENDING = "pending";
	static final String UNKNOWN = "unknown";
	static final String MISSING = "missing";

	/** The groups that describe a missing value; they are listed after named groups and never ranked. */
	private static final Set<String> MISSING_GROUPS = Set.of("unknown", "unattributed", "other");

	/** The order the statuses list in: ranked rows first, missing-value rows last. */
	private static final Map<String, Integer> STATUS_ORDER = Map.of(
		RANKED, 0,
		TOO_FEW, 1,
		PENDING, 2,
		UNKNOWN, 3,
		MISSING, 4);

	/**
	 * One acquisition group's cohort figures before ranking.
	 *
	 * @param group          the group label the answer reports
	 * @param cohortSize     the group's entrants, or null when unknown
	 * @param retention      the group's day 7 return rate, or null when it has no settled cohort
	 * @param immatureCohorts the group's cohorts whose outcome day is not settled yet
	 */
	record GroupFigures(String group, Long cohortSize, Double retention, Long immatureCohorts) {
	}

	/**
	 * Ranks acquisition groups by their settled return rate. Ties go to the larger cohort, then to the group name, so
	 * the order never changes between reads.
	 *
	 * @param groups the acquisition groups to rank
	 * @param limit  the most rows to return
	 * @return the ranked rows, cut to {@code limit}, with rank numbers only on ranked rows
	 */
	static List<RetentionRankingRow> rank(List<GroupFigures> groups, int limit) {
		List<ScoredGroup> scored = new ArrayList<>(groups.size());
		for (GroupFigures group : groups) {
			scored.add(new ScoredGroup(group, statusOf(group)));
		}
		scored.sort(Comparator
			.comparingInt((ScoredGroup entry) -> STATUS_ORDER.get(entry.status()))
			.thenComparing((ScoredGroup entry) -> rateOf(entry.group()), Comparator.reverseOrder())
			.thenComparing((ScoredGroup entry) -> cohortOf(entry.group()), Comparator.reverseOrder())
			.thenComparing(entry -> entry.group().group()));
		int size = Math.min(Math.max(limit, 0), scored.size());
		List<RetentionRankingRow> rows = new ArrayList<>(size);
		int nextRank = 1;
		for (int index = 0; index < size; index++) {
			ScoredGroup entry = scored.get(index);
			GroupFigures group = entry.group();
			rows.add(new RetentionRankingRow(group.group(), entry.status(),
				RANKED.equals(entry.status()) ? nextRank++ : null, group.cohortSize(), group.retention()));
		}
		return rows;
	}

	private static String statusOf(GroupFigures group) {
		if (MISSING_GROUPS.contains(group.group())) {
			return MISSING;
		}
		if (hasValue(group)) {
			return group.cohortSize() >= SAMPLE_FLOOR ? RANKED : TOO_FEW;
		}
		if (group.immatureCohorts() != null && group.immatureCohorts() > 0) {
			return PENDING;
		}
		return UNKNOWN;
	}

	private static boolean hasValue(GroupFigures group) {
		return group.retention() != null && group.cohortSize() != null && group.cohortSize() > 0;
	}

	private static double rateOf(GroupFigures group) {
		return hasValue(group) ? group.retention() : 0.0;
	}

	private static long cohortOf(GroupFigures group) {
		return group.cohortSize() == null ? 0L : group.cohortSize();
	}

	private record ScoredGroup(GroupFigures group, String status) {
	}
}
