package cc.fascinated.prism.analytics.query.config;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.shared.Aggregation;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(QueryProperties.class)
public class QueryConfiguration {

	/**
	 * Lists the actor metric names in the spec's `aggregation` enums beside the event reductions. Both sets are
	 * accepted by the query endpoint, and the enums are read from the Java enums so the spec cannot drift from them.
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
			for (String schemaName : List.of("QueryMetric", "QueryRequest")) {
				Schema<?> querySchema = openApi.getComponents().getSchemas().get(schemaName);
				@SuppressWarnings("unchecked")
				Schema<String> aggregation = (Schema<String>) querySchema.getProperties().get("aggregation");
				aggregation.setEnum(aggregationNames);
			}
		};
	}
}
