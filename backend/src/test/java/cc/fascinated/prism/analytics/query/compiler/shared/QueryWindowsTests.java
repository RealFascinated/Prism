package cc.fascinated.prism.analytics.query.compiler.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.TestProperties;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class QueryWindowsTests {

	private final QueryWindows windows = new QueryWindows(TestProperties.query());

	private static QueryRequest request(String interval, String minInterval, String from, String to) {
		return new QueryRequest("purchase", null, "count", null, null, null, interval, from, to, null, null, null, null,
			null, null, null, minInterval, null, null, null, null, null, null, null);
	}

	private static long buckets(QueryWindow window) {
		return (window.toEpoch() - window.fromEpoch()) / window.interval().seconds();
	}

	@Test
	void autoPicksTheDocumentedWidthForCommonRanges() {
		assertThat(windows.resolve(request("auto", null, "2026-03-01T00:00:00Z", "2026-03-02T00:00:00Z"), false).interval())
			.isEqualTo(QueryInterval.TWO_MINUTES);
		assertThat(windows.resolve(request("auto", null, "2026-03-01T00:00:00Z", "2026-03-08T00:00:00Z"), false).interval())
			.isEqualTo(QueryInterval.FIFTEEN_MINUTES);
		assertThat(windows.resolve(request("auto", null, "2026-03-01T00:00:00Z", "2026-03-31T00:00:00Z"), false).interval())
			.isEqualTo(QueryInterval.ONE_HOUR);
	}

	@Test
	void autoWithMinIntervalNeverFailsOnLongRangesAlignedOrNot() {
		String[][] ranges = {{"2026-03-01T00:00:00Z", "2026-03-02T00:00:00Z"},
			{"2026-03-01T00:00:07Z", "2026-03-01T17:13:41Z"}, {"2026-03-01T00:00:00Z", "2026-03-01T16:40:00Z"},
			{"2026-03-01T00:00:01Z", "2026-03-01T16:40:00Z"}, {"2026-03-01T03:17:00Z", "2026-04-20T00:00:00Z"}};
		for (String[] range : ranges) {
			QueryWindow window = windows.resolve(request("auto", "30s", range[0], range[1]), false);
			assertThat(window.interval().seconds()).isGreaterThanOrEqualTo(30);
			assertThat(buckets(window)).isLessThanOrEqualTo(2000);
		}
	}

	@Test
	void autoWidensWhenAlignmentPushesTheRangeOverTheCap() {
		QueryProperties tight = limits(Map.of("prism.query.max-buckets", 10, "prism.query.auto-target-points", 10));
		QueryWindow window = new QueryWindows(tight).resolve(request("auto", null, "2026-03-01T00:00:30Z",
			"2026-03-01T00:10:30Z"), false);
		assertThat(buckets(window)).isLessThanOrEqualTo(10);
		assertThat(window.interval().seconds()).isGreaterThan(60);
	}

	@Test
	void autoRespectsMinIntervalWhenWidening() {
		QueryProperties tight = limits(Map.of("prism.query.max-buckets", 100));
		QueryWindow window = new QueryWindows(tight).resolve(request("auto", "5m", "2026-03-01T00:00:00Z",
			"2026-03-01T06:00:00Z"), false);
		assertThat(window.interval().seconds()).isGreaterThanOrEqualTo(300);
		assertThat(buckets(window)).isLessThanOrEqualTo(100);
	}

	@Test
	void fixedIntervalStillFailsOverTheCap() {
		assertThatThrownBy(() -> windows.resolve(request("30s", null, "2026-03-01T00:00:00Z", "2026-03-02T00:00:00Z"), false))
			.isInstanceOfSatisfying(ApiException.class, (exception) -> {
				assertThat(exception.getCode()).isEqualTo("invalid_query");
				assertThat(exception.getMessage()).contains("more than 2000 points");
			});
		assertThatThrownBy(() -> windows.resolve(request("1m", null, "2026-03-01T00:00:30Z", "2026-03-02T09:20:30Z"), false))
			.isInstanceOf(ApiException.class);
	}

	@Test
	void autoStillFailsWhenEvenTheWidestIntervalIsTooNarrow() {
		QueryProperties tight = limits(Map.of("prism.query.max-buckets", 5));
		assertThatThrownBy(() -> new QueryWindows(tight).resolve(request("auto", null, "2026-03-01T00:00:00Z",
			"2026-03-20T00:00:00Z"), false)).isInstanceOf(ApiException.class);
	}

	private static QueryProperties limits(Map<String, Object> values) {
		return new Binder(new MapConfigurationPropertySource(values)).bindOrCreate("prism.query", QueryProperties.class);
	}
}
