package cc.fascinated.prism.minecraft.paper.platform;

import cc.fascinated.prism.minecraft.config.DiskPluginConfigFile;
import cc.fascinated.prism.minecraft.config.PluginCollectors;
import cc.fascinated.prism.minecraft.config.PluginConfigFile;
import cc.fascinated.prism.minecraft.config.PluginSessions;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

public final class PaperConfigFile implements PluginConfigFile {

	private final DiskPluginConfigFile delegate;

	public PaperConfigFile(Path file) {
		Set<String> paths = new HashSet<>(PluginSessions.PATHS);
		paths.addAll(PluginCollectors.PATHS);
		paths.add(ENTRY_REPORTING_PATH);
		delegate = new DiskPluginConfigFile(file, PaperConfigFile.class, Set.copyOf(paths));
	}

	@Override
	public String readText() throws IOException {
		return delegate.readText();
	}

	@Override
	public void writeText(String text) throws IOException {
		delegate.writeText(text);
	}

	@Override
	public String defaultText() throws IOException {
		return delegate.defaultText();
	}

	@Override
	public Set<String> platformPaths() {
		return delegate.platformPaths();
	}
}
