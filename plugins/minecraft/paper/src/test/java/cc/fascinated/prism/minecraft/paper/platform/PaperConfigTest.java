package cc.fascinated.prism.minecraft.paper.platform;

import cc.fascinated.prism.minecraft.config.PluginConfigLoad;
import cc.fascinated.prism.minecraft.config.PluginConfigLoader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

final class PaperConfigTest {

	static Stream<Arguments> outOfRangePackagedSettings() {
		return Stream.of(
			Arguments.of("max-types: 64", "max-types: 300", "collectors.mobs.max-types"),
			Arguments.of("world-size:\n    enabled: true\n    interval: 30m", "world-size:\n    enabled: true\n    interval: 1m", "collectors.world-size.interval")
		);
	}

	@ParameterizedTest
	@MethodSource("outOfRangePackagedSettings")
	void testOutOfRangePackagedSettingIsRejected(String original, String replacement, String setting, @TempDir Path directory) throws IOException {
		PaperConfigFile defaults = new PaperConfigFile(directory.resolve("unused.yml"));
		String text = defaults.defaultText().replace(original, replacement);
		Path file = directory.resolve("config.yml");
		Files.writeString(file, text);

		PluginConfigLoad load = PluginConfigLoader.load(new PaperConfigFile(file));

		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> setting.equals(fault.setting())), load.faults().toString());
	}
}
