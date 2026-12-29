package cc.fascinated.prism.analytics.actor.engine;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.engine.Compactor.Size;
import cc.fascinated.prism.analytics.actor.engine.Compactor.StoredSizes;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StoredSizesTests {

	private static final long GENERATION = 1;
	private static final long RECENT = 2;

	@ParameterizedTest
	@CsvSource({
		"100000, 100000000, 9000, 460000000, true",
		"100000, 100000000, 60000, 40000000, true",
		"100000, 100000000, 9000, 40000000, false",
		"100, 100000, 300, 9000000, false"
	})
	void regressionFewButLargeChangedDocumentsAreMergedToo(long rows, long bytes, long changedRows, long changedBytes,
		boolean due) {
		KindHead head = new KindHead(UUID.randomUUID(), "player", 1, false, "minecraft", 90, 1, false, 1, GENERATION,
			List.of(RECENT), null, 5, 0, 0, 0, 0, 0, 0, List.of(), new RoutedNames(Map.of()));
		StoredSizes stored = new StoredSizes(Map.of(GENERATION, new Size(rows, bytes)),
			Map.of(RECENT, new Size(changedRows, changedBytes)));

		assertThat(stored.isCompactionDue(head)).isEqualTo(due);
	}
}
