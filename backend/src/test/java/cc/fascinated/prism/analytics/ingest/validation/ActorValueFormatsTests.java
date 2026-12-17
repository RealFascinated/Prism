package cc.fascinated.prism.analytics.ingest.validation;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

class ActorValueFormatsTests {

	private static final List<String> PLATFORMS = List.of("java", "bedrock");

	@Test
	void enumAcceptsOnlyTheDeclaredValuesExactly() {
		assertThat(ActorValueFormats.normalize(ValueFormat.ENUM, "java", 7, PLATFORMS)).contains("java");
		assertThat(ActorValueFormats.normalize(ValueFormat.ENUM, "bedrock", 7, PLATFORMS)).contains("bedrock");
		assertThat(ActorValueFormats.normalize(ValueFormat.ENUM, "Java", 7, PLATFORMS)).isEmpty();
		assertThat(ActorValueFormats.normalize(ValueFormat.ENUM, "pocket", 7, PLATFORMS)).isEmpty();
	}

	@Test
	void enumRefusesAValueLongerThanTheMaxLength() {
		assertThat(ActorValueFormats.normalize(ValueFormat.ENUM, "bedrock", 3, List.of("bedrock"))).isEmpty();
	}
}
