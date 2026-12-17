package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.status.PluginFault;
import java.util.List;

/** The {@code server} section: the name shown in Prism and the identity that keeps this server's history apart. */
@ConfigSection
public final class ServerSection implements ValidatedSection {

	private static final int MAX_NAME_CODE_POINTS = 64;

	@ConfigKey(comment = "Choose a name to show in Prism. You can rename this server at any time.")
	@Required(message = "Enter a name to show in Prism.")
	public String name = "";

	@ConfigKey(comment = "Leave this ID alone. Do not copy it to another server. Delete this line to get a new ID.")
	@GeneratedServerId
	public String id = "";

	@Override
	public void validate(List<PluginFault> faults) {
		if (name.isEmpty()) {
			return;
		}
		boolean printable = name.codePoints().noneMatch(Character::isISOControl);
		if (!printable || name.codePointCount(0, name.length()) > MAX_NAME_CODE_POINTS) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, "server.name", "Use 1 to 64 printable characters for the server name."));
		}
	}
}
