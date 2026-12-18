package cc.fascinated.prism.platform.mcp.preview;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QuerySeries;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class PanelPreviewerStatValueTests {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Instant RANGE_END = Instant.ofEpochSecond(7500);

	private static QueryResponse hourly(Double... values) {
		return new QueryResponse(Instant.EPOCH, RANGE_END, 1, "hour", List.of(0L, 3600L, 7200L),
			List.of(new QuerySeries(null, Map.of(), List.of(values))), null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	static Stream<Arguments> lastValues() {
		return Stream.of(
			Arguments.of("{\"aggregation\":\"sum\",\"inner\":{\"aggregation\":\"latest\"}}", new Double[] {0.0, 0.0, 86.0}, 86.0),
			Arguments.of("{\"aggregation\":\"count\"}", new Double[] {5.0, 8.0, 1.0}, 8.0),
			Arguments.of("{\"aggregation\":\"latest\"}", new Double[] {5.0, 8.0, 1.0}, 1.0));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("lastValues")
	void statPreviewSkipsTheFillingBucketWhenTheQueryUndercounts(String query, Double[] values, double expected) {
		Instant requestedTo = PanelPreviewer.undercountsWhileFilling(JSON.readTree(query)) ? RANGE_END : null;

		assertThat(PanelPreviewer.statValue(hourly(values), "last", requestedTo)).isEqualTo(expected);
	}
}
