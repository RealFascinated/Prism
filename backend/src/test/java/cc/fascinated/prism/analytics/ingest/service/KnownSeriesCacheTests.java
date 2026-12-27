package cc.fascinated.prism.analytics.ingest.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class KnownSeriesCacheTests {

	@Test
	void regressionALookupThatRacedADeletionDoesNotRememberTheDeletedSeries() {
		KnownSeriesCache cache = new KnownSeriesCache();
		UUID projectId = UUID.randomUUID();
		long lookupGeneration = cache.generation();

		cache.forgetMetrics(projectId, List.of("m"));
		cache.remember(lookupGeneration, projectId, "m", 1L, MetricKind.COUNTER);

		assertThat(cache.kindOf(projectId, "m", 1L)).isNull();
	}
}
