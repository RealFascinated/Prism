package cc.fascinated.prism.analytics.query.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class UsageRowTests {

	@Test
	void regressionGetStringReturnsNullForANullColumn() {
		Map<String, Object> values = new HashMap<>();
		values.put("group", null);

		assertThat(new UsageRow(values).getString("group")).isNull();
	}
}
