package cc.fascinated.prism.platform.mcp.guide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.compiler.shared.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.FilterOperator;
import cc.fascinated.prism.analytics.query.service.ActorQueryService;
import cc.fascinated.prism.support.QueryCompilers;
import cc.fascinated.prism.support.TestProperties;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryInterval;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.validation.VariableReferences;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the guide true: its examples must pass the real validator, its placeholders must resolve and its lists of
 * allowed values must cover everything the schema and the query layer accept.
 */
class DashboardGuideTests {

	private static final int INSTRUCTIONS_SIZE_CAP = 2000;
	private static final Pattern EXAMPLE = Pattern.compile("```json (panel|dashboard)\\n(.*?)\\n```", Pattern.DOTALL);
	private static final UUID PROJECT = UUID.fromString("11111111-2222-3333-4444-555555555555");

	private final JsonMapper mapper = JsonMapper.builder().build();
	private final QueryProperties queryProperties = TestProperties.query();
	private final IngestProperties ingestProperties = TestProperties.ingest();
	private final DashboardDefinitionValidator validator = new DashboardDefinitionValidator(
		QueryCompilers.create(queryProperties, ingestProperties), Mockito.mock(ActorQueryService.class), ingestProperties,
		queryProperties, mapper,
		Clock.fixed(Instant.parse("2026-03-01T12:00:00Z"), ZoneOffset.UTC));
	private final DashboardGuide guide = new DashboardGuide(validator, queryProperties);

	private String wholeGuide() {
		return Arrays.stream(GuideTopic.values()).map(guide::text).reduce("", (left, right) -> left + "\n" + right);
	}

	@Test
	void everyTopicRendersWithoutPlaceholdersLeft() {
		for (GuideTopic topic : GuideTopic.values()) {
			assertThat(guide.text(topic)).as(topic.id()).isNotBlank().doesNotContain("{{");
		}
	}

	@Test
	void theIndexListsEveryTopicWithItsSummary() {
		String index = guide.read(null);

		for (GuideTopic topic : GuideTopic.values()) {
			assertThat(index).contains("`" + topic.id() + "`: " + topic.summary());
		}
		assertThat(guide.read("  ")).isEqualTo(index);
	}

	@Test
	void aTopicReturnsItsText() {
		assertThat(guide.read("queries")).isEqualTo(guide.text(GuideTopic.QUERIES));
	}

	@Test
	void anUnknownTopicNamesTheKnownOnes() {
		assertThatThrownBy(() -> guide.read("nope")).isInstanceOfSatisfying(ApiException.class, (exception) -> {
			assertThat(exception.getCode()).isEqualTo("unknown_topic");
			assertThat(exception.getMessage()).contains("recipes");
		});
	}

	@Test
	void everyTaggedExampleIsAValidDashboard() throws Exception {
		int examples = 0;
		for (GuideTopic topic : GuideTopic.values()) {
			Matcher matcher = EXAMPLE.matcher(guide.text(topic));
			while (matcher.find()) {
				examples++;
				JsonNode example = mapper.readTree(matcher.group(2));
				JsonNode definition = "panel".equals(matcher.group(1)) ? wrapPanel(example) : example;
				assertThat(validator.collectProblems(PROJECT, definition))
					.as("example %d of %s", examples, topic.id()).isEmpty();
				validator.validate(PROJECT, definition);
			}
		}
		assertThat(examples).isGreaterThan(10);
	}

	@Test
	void everyRecipeAndTheExamplesTopicHaveExamples() {
		assertThat(EXAMPLE.matcher(guide.text(GuideTopic.RECIPES)).results().count()).isGreaterThanOrEqualTo(6);
		assertThat(EXAMPLE.matcher(guide.text(GuideTopic.EXAMPLES)).results().count()).isGreaterThanOrEqualTo(1);
	}

	@Test
	void theGuideUsesTheCurrentSchemaVersion() {
		assertThat(guide.text(GuideTopic.OVERVIEW)).contains("exactly " + DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void everyEnumValueOfTheSchemaAppearsInTheGuide() {
		String text = wholeGuide();
		Set<String> values = new LinkedHashSet<>();
		collectEnums(validator.schemaDocument(), values);

		assertThat(values).isNotEmpty();
		for (String value : values) {
			assertThat(text).as("schema value %s", value).contains("`" + value + "`");
		}
	}

	@Test
	void theGuideExplainsThatRateFormatsFollowTheQueryDenominator() {
		String formats = guide.text(GuideTopic.DISPLAY_AND_FORMATS);

		assertThat(formats).contains("never convert").contains("events_per_minute").contains("milliseconds_per_second");
		assertThat(guide.text(GuideTopic.PITFALLS)).contains("Rate format that does not match `per`");
	}

	@Test
	void everyAggregationOperatorAndIntervalAppearsInTheGuide() {
		String text = wholeGuide();

		for (Aggregation aggregation : Aggregation.values()) {
			assertThat(text).contains("`" + aggregation.wireName() + "`");
		}
		for (FilterOperator operator : FilterOperator.values()) {
			assertThat(text).contains("`" + operator.wireName() + "`");
		}
		for (QueryInterval interval : QueryInterval.values()) {
			assertThat(text).contains("`" + interval.wireName() + "`");
		}
	}

	@Test
	void aggregationTableSaysWhichOnesTakeAProperty() {
		String table = guide.text(GuideTopic.AGGREGATIONS);

		assertThat(table).contains("| `avg` | optional, numeric (default: the event value) | no value |");
		assertThat(table).contains("| `unique` | required, any property | 0 |");
		assertThat(table).contains("| `count` | no | 0 |");
	}

	@Test
	void serverInstructionsStayUnderTheirSizeCap() {
		YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
		yaml.setResources(new ClassPathResource("application.yml"));
		String instructions = yaml.getObject().getProperty("spring.ai.mcp.server.instructions");

		assertThat(instructions).isNotBlank();
		assertThat(instructions.length()).isLessThanOrEqualTo(INSTRUCTIONS_SIZE_CAP);
	}

	@Test
	void problemPathsPointToTheTopicThatExplainsThem() {
		assertThat(GuideTopic.forPath("panels[0].grid")).isEqualTo(GuideTopic.LAYOUT);
		assertThat(GuideTopic.forPath("panels[0].display.y_axis")).isEqualTo(GuideTopic.DISPLAY_AND_FORMATS);
		assertThat(GuideTopic.forPath("panels[0].query.filters[0]")).isEqualTo(GuideTopic.FILTERS_AND_VARIABLES);
		assertThat(GuideTopic.forPath("panels[0].query")).isEqualTo(GuideTopic.QUERIES);
		assertThat(GuideTopic.forPath("variables[0].property")).isEqualTo(GuideTopic.FILTERS_AND_VARIABLES);
		assertThat(GuideTopic.forPath("schema_version")).isEqualTo(GuideTopic.OVERVIEW);
	}

	@Test
	void toolTextNamesParametersLikeTheRealToolsDo() throws Exception {
		Set<String> realParameters = new LinkedHashSet<>();
		List<String> texts = new ArrayList<>(List.of(instructions()));
		texts.add(wholeGuide());
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class));
		for (var candidate : scanner.findCandidateComponents("cc.fascinated.prism.platform.mcp.tool")) {
			for (Method method : Class.forName(candidate.getBeanClassName()).getDeclaredMethods()) {
				McpTool tool = method.getAnnotation(McpTool.class);
				if (tool == null) {
					continue;
				}
				texts.add(tool.description());
				for (Parameter parameter : method.getParameters()) {
					McpToolParam annotation = parameter.getAnnotation(McpToolParam.class);
					if (annotation != null) {
						realParameters.add(parameter.getName());
						texts.add(annotation.description());
					}
				}
			}
		}
		Set<String> definitionFields = new LinkedHashSet<>();
		collectPropertyNames(validator.schemaDocument(), definitionFields);
		definitionFields.addAll(Set.of("actor_id", "event_name"));
		Set<String> wrongNames = realParameters.stream().map(DashboardGuideTests::toSnakeCase)
			.filter((snake) -> !realParameters.contains(snake))
			.filter((snake) -> !definitionFields.contains(snake)).collect(Collectors.toCollection(LinkedHashSet::new));

		assertThat(realParameters).contains("dryRun", "expectedVersion", "includeDefinition", "eventName");
		for (String text : texts) {
			for (String wrongName : wrongNames) {
				assertThat(text).as("snake_case spelling of the parameter " + wrongName).doesNotContain(wrongName);
			}
		}
	}

	private String instructions() {
		YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
		yaml.setResources(new ClassPathResource("application.yml"));
		return yaml.getObject().getProperty("spring.ai.mcp.server.instructions");
	}

	private static String toSnakeCase(String camelCase) {
		return camelCase.replaceAll("([A-Z])", "_$1").toLowerCase();
	}

	private static void collectPropertyNames(JsonNode node, Set<String> names) {
		if (node.isObject()) {
			for (String name : node.propertyNames()) {
				if (name.equals("properties") && node.get(name).isObject()) {
					names.addAll(node.get(name).propertyNames());
				}
				collectPropertyNames(node.get(name), names);
			}
		} else if (node.isArray()) {
			node.forEach((child) -> collectPropertyNames(child, names));
		}
	}

	private JsonNode wrapPanel(JsonNode panel) {
		List<String> variables = new ArrayList<>();
		Matcher reference = VariableReferences.REFERENCE.matcher(panel.toString());
		while (reference.find()) {
			variables.add("{\"name\":\"" + reference.group(1) + "\",\"property\":\"" + reference.group(1) + "\"}");
		}
		return mapper.readTree("{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION
			+ ",\"time\":{\"from\":\"now-24h\",\"to\":\"now\"},\"variables\":[" + String.join(",", variables)
			+ "],\"panels\":[" + panel + "]}");
	}

	private static void collectEnums(JsonNode node, Set<String> values) {
		if (node.isObject()) {
			for (String name : node.propertyNames()) {
				if (name.equals("enum") && node.get(name).isArray()) {
					node.get(name).forEach((value) -> values.add(value.asString()));
				} else {
					collectEnums(node.get(name), values);
				}
			}
		} else if (node.isArray()) {
			node.forEach((child) -> collectEnums(child, values));
		}
	}
}
