package cc.fascinated.prism.analytics.query.config;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.shared.Aggregation;
import cc.fascinated.prism.analytics.query.service.ActorRetentionService;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({QueryProperties.class, QueryBatchProperties.class})
public class QueryConfiguration {

	/**
	 * Lists the aggregation names in the spec's `aggregation` enums: the event reductions and the available actor
	 * metrics for both schemas, and the actor answers (retention matrix and return interval) for the query request only,
	 * since a metric cannot ask for them. The enums are read from the Java enums so the spec cannot drift from them.
	 *
	 * @return the customizer that rewrites the `aggregation` enums of the query schemas
	 */
	@Bean
	GlobalOpenApiCustomizer queryAggregationNames() {
		return (openApi) -> {
			List<String> aggregationNames = Stream.concat(
				Arrays.stream(Aggregation.values()).map(Aggregation::wireName),
				Arrays.stream(ActorMetric.values()).filter(ActorMetric::available).map(ActorMetric::wireName)
			).distinct().toList();
			List<String> actorAnswerNames = List.of(ActorRetentionService.RETENTION_CURVE,
				ActorRetentionService.AVERAGE_RETURN_INTERVAL);
			Map<String, List<String>> enumsBySchema = Map.of(
				"QueryMetric", aggregationNames,
				"QueryRequest", Stream.concat(aggregationNames.stream(), actorAnswerNames.stream()).toList());
			enumsBySchema.forEach((schemaName, names) -> {
				Schema<?> querySchema = openApi.getComponents().getSchemas().get(schemaName);
				@SuppressWarnings("unchecked")
				Schema<String> aggregation = (Schema<String>) querySchema.getProperties().get("aggregation");
				aggregation.setEnum(names);
			});
		};
	}
}
