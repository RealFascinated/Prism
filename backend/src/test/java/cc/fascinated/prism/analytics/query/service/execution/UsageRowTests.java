package cc.fascinated.prism.analytics.query.service.execution;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class UsageRowTests {

	@Test
	void regressionGetStringReturnsNullForANullColumn() {
		UsageRow row = new UsageRow(new ColumnPositions(List.of("group")), new Object[] {null});

		assertThat(row.getString("group")).isNull();
	}
}
