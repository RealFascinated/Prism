package cc.fascinated.prism.minecraft.paper.platform;

import cc.fascinated.prism.minecraft.config.PluginConfigLoad;
import cc.fascinated.prism.minecraft.config.PluginConfigLoader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PaperConfigTest {

	@Test
	void testPackagedConfigAcceptsItsSessionsSettings(@TempDir Path directory) {
		PaperConfigFile configFile = new PaperConfigFile(directory.resolve("config.yml"));

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertTrue(load.faults().stream().noneMatch((fault) -> fault.setting() != null && fault.setting().startsWith("sessions.")),
			load.faults().toString());
	}

	@Test
	void testPackagedConfigAcceptsItsCollectorSettings(@TempDir Path directory) {
		PaperConfigFile configFile = new PaperConfigFile(directory.resolve("config.yml"));

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertTrue(load.faults().stream().noneMatch((fault) -> fault.setting() != null && fault.setting().startsWith("collectors.")),
			load.faults().toString());
	}

	@Test
	void testMaxTypesOutsideItsRangeIsRejected(@TempDir Path directory) throws IOException {
		PaperConfigFile defaults = new PaperConfigFile(directory.resolve("unused.yml"));
		String text = defaults.defaultText().replace("max-types: 64", "max-types: 300");
		Path file = directory.resolve("config.yml");
		Files.writeString(file, text);

		PluginConfigLoad load = PluginConfigLoader.load(new PaperConfigFile(file));

		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> "collectors.mobs.max-types".equals(fault.setting())), load.faults().toString());
	}

	@Test
	void testWorldSizeIntervalBelowFiveMinutesIsRejected(@TempDir Path directory) throws IOException {
		PaperConfigFile defaults = new PaperConfigFile(directory.resolve("unused.yml"));
		String text = defaults.defaultText().replace(
			"world-size:\n    enabled: true\n    interval: 30m",
			"world-size:\n    enabled: true\n    interval: 1m"
		);
		Path file = directory.resolve("config.yml");
		Files.writeString(file, text);

		PluginConfigLoad load = PluginConfigLoader.load(new PaperConfigFile(file));

		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> "collectors.world-size.interval".equals(fault.setting())), load.faults().toString());
	}
}
