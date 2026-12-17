package cc.fascinated.prism.analytics.dashboard.validation;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.layout.LayoutSizes;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.service.ActorQueryService;
import cc.fascinated.prism.support.QueryCompilers;
import cc.fascinated.prism.support.TestProperties;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the limits of {@code dashboard/definition.schema.json} in step with the query and ingest settings that enforce
 * them: the file holds the default, the settings may tighten or widen it, and the validator fills the live schema from
 * them. The frontend mirrors the file, so changing a default means changing it in both places.
 */
class DashboardSchemaLimitsTests {

	private final JsonMapper mapper = JsonMapper.builder().build();

	private JsonNode schemaFile() throws Exception {
		try (InputStream stream = new ClassPathResource("dashboard/definition.schema.json").getInputStream()) {
			return mapper.readTree(stream);
		}
	}

	private DashboardDefinitionValidator validator(QueryProperties queryProperties, IngestProperties ingestProperties) {
		return new DashboardDefinitionValidator(QueryCompilers.create(queryProperties, ingestProperties),
			Mockito.mock(ActorQueryService.class), ingestProperties, queryProperties, mapper, Clock.fixed(Instant.parse("2026-03-01T12:00:00Z"), ZoneOffset.UTC));
	}

	@Test
	void theSchemaFileHoldsTheDefaultQueryAndIngestLimits() throws Exception {
		JsonNode schema = schemaFile();
		QueryProperties queryProperties = TestProperties.query();
		IngestProperties ingestProperties = TestProperties.ingest();

		assertThat(schema.at("/$defs/filters/maxItems").asInt()).isEqualTo(queryProperties.maxFilters());
		assertThat(schema.at("/$defs/query/properties/group_by/maxItems").asInt())
			.isEqualTo(queryProperties.maxGroupBy());
		assertThat(schema.at("/$defs/query/properties/inner/properties/group_by/maxItems").asInt())
			.isEqualTo(queryProperties.maxGroupBy());
		assertThat(schema.at("/properties/variables/items/properties/property/maxLength").asInt())
			.isEqualTo(ingestProperties.maxPropertyKeyLength());
		assertThat(schema.at("/properties/panels/items/properties/grid/properties/x/maximum").asInt())
			.isEqualTo(LayoutSizes.GRID_COLUMNS - 1);
		assertThat(schema.at("/properties/panels/items/properties/grid/properties/w/maximum").asInt())
			.isEqualTo(LayoutSizes.GRID_COLUMNS);
		assertThat(schema.at("/properties/panels/items/then/properties/grid/properties/w/const").asInt())
			.isEqualTo(LayoutSizes.GRID_COLUMNS);
	}

	@Test
	void theLiveSchemaFollowsConfiguredLimits() {
		Binder binder = new Binder(new MapConfigurationPropertySource(Map.of(
			"prism.query.max-groups", 25,
			"prism.query.max-group-by", 5,
			"prism.query.max-filters", 7,
			"prism.ingest.max-property-key-length", 77)));
		QueryProperties queryProperties = binder.bindOrCreate("prism.query", QueryProperties.class);
		IngestProperties ingestProperties = binder.bindOrCreate("prism.ingest", IngestProperties.class);

		JsonNode schema = validator(queryProperties, ingestProperties).schemaDocument();

		assertThat(schema.at("/$defs/query/properties/limit/maximum").asInt()).isEqualTo(25);
		assertThat(schema.at("/$defs/filters/maxItems").asInt()).isEqualTo(7);
		assertThat(schema.at("/$defs/query/properties/group_by/maxItems").asInt()).isEqualTo(5);
		assertThat(schema.at("/$defs/query/properties/inner/properties/group_by/maxItems").asInt()).isEqualTo(5);
		assertThat(schema.at("/properties/variables/items/properties/property/maxLength").asInt()).isEqualTo(77);
	}
}
