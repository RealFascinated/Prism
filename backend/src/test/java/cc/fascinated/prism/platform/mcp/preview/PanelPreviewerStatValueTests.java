package cc.fascinated.prism.platform.mcp.preview;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QuerySeries;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PanelPreviewerStatValueTests {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Instant RANGE_END = Instant.ofEpochSecond(7500);

	private static QueryResponse hourly(Double... values) {
		return new QueryResponse(Instant.EPOCH, RANGE_END, 1, "hour", List.of(0L, 3600L, 7200L),
			List.of(new QuerySeries(null, Map.of(), List.of(values))), null, null, null, null, null, null, null, null);
	}

	private static Double lastFor(String query, Double... values) {
		Instant requestedTo = PanelPreviewer.undercountsWhileFilling(JSON.readTree(query)) ? RANGE_END : null;
		return PanelPreviewer.statValue(hourly(values), "last", requestedTo);
	}

	@Test
	void sumWithInnerLatestKeepsTheFillingBucket() {
		assertThat(lastFor("{\"aggregation\":\"sum\",\"inner\":{\"aggregation\":\"latest\"}}", 0.0, 0.0, 86.0))
			.isEqualTo(86.0);
	}

	@Test
	void plainCountSkipsTheFillingBucket() {
		assertThat(lastFor("{\"aggregation\":\"count\"}", 5.0, 8.0, 1.0)).isEqualTo(8.0);
	}

	@Test
	void latestUsesTheNewestBucket() {
		assertThat(lastFor("{\"aggregation\":\"latest\"}", 5.0, 8.0, 1.0)).isEqualTo(1.0);
	}
}
