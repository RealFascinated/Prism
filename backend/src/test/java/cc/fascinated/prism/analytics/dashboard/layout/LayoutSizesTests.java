package cc.fascinated.prism.analytics.dashboard.layout;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class LayoutSizesTests {

	@Test
	void everyDataPanelTypeOfTheSchemaHasSizes() throws Exception {
		try (InputStream stream = new ClassPathResource("dashboard/definition.schema.json").getInputStream()) {
			JsonNode schema = JsonMapper.builder().build().readTree(stream);
			List<String> types = new ArrayList<>();
			schema.at("/properties/panels/items/properties/type/enum").forEach((type) -> types.add(type.asString()));
			assertThat(types).isNotEmpty();
			for (String type : types) {
				if (!"row".equals(type)) {
					assertThat(LayoutSizes.of(type)).as(type).isPresent();
				}
			}
		}
	}

	@Test
	void defaultsAreNeverBelowTheMinimumAndFitTheGrid() throws Exception {
		try (InputStream stream = new ClassPathResource("dashboard/definition.schema.json").getInputStream()) {
			List<String> types = new ArrayList<>();
			JsonMapper.builder().build().readTree(stream).at("/properties/panels/items/properties/type/enum")
				.forEach((type) -> types.add(type.asString()));
			for (String type : types) {
				if (!"row".equals(type)) {
					LayoutSizes.PanelSizes sizes = LayoutSizes.of(type).orElseThrow();
					assertThat(sizes.defaultSize().w()).isBetween(sizes.minSize().w(), 24);
					assertThat(sizes.defaultSize().h()).isGreaterThanOrEqualTo(sizes.minSize().h());
				}
			}
		}
		assertThat(LayoutSizes.of("row")).isEmpty();
	}
}
