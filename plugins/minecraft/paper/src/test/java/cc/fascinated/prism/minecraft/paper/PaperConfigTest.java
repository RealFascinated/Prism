package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.minecraft.PluginConfigLoad;
import cc.fascinated.prism.minecraft.PluginConfigLoader;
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
}
