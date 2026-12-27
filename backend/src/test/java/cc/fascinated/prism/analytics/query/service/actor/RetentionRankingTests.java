package cc.fascinated.prism.analytics.query.service.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.query.dto.retention.RetentionRankingRow;
import java.util.List;
import org.junit.jupiter.api.Test;

class RetentionRankingTests {

	@Test
	void ranksSettledGroupsAboveTheFloorAndListsOtherStatusesLast() {
		List<RetentionRanking.GroupFigures> groups = List.of(
			new RetentionRanking.GroupFigures("unknown", 4L, 0.9, 0L),
			new RetentionRanking.GroupFigures("too-few", 5L, 0.9, 0L),
			new RetentionRanking.GroupFigures("delayed", 20L, null, 1L),
			new RetentionRanking.GroupFigures("tie-b", 20L, 0.5, 0L),
			new RetentionRanking.GroupFigures("tie-a", 20L, 0.5, 0L),
			new RetentionRanking.GroupFigures("best", 30L, 0.75, 0L));

		List<RetentionRankingRow> rows = RetentionRanking.rank(groups, 10);

		assertThat(rows).extracting(RetentionRankingRow::group).containsExactly(
			"best", "tie-a", "tie-b", "too-few", "delayed", "unknown");
		assertThat(rows).extracting(RetentionRankingRow::rank).containsExactly(1, 2, 3, null, null, null);
		assertThat(rows).extracting(RetentionRankingRow::status)
			.containsExactly("ranked", "ranked", "ranked", "too_few", "pending", "missing");
	}

	@Test
	void theLimitCutsTheRankedRowsAndKeepsTheirRanks() {
		List<RetentionRanking.GroupFigures> groups = List.of(
			new RetentionRanking.GroupFigures("first", 20L, 0.2, 0L),
			new RetentionRanking.GroupFigures("second", 20L, 0.4, 0L),
			new RetentionRanking.GroupFigures("third", 20L, 0.6, 0L));

		List<RetentionRankingRow> rows = RetentionRanking.rank(groups, 2);

		assertThat(rows).extracting(RetentionRankingRow::group).containsExactly("third", "second");
		assertThat(rows).extracting(RetentionRankingRow::rank).containsExactly(1, 2);
	}
}
