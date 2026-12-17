package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.status.PluginFault;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;

/** The {@code prism} section: where events are sent and the secret key that authorises them. */
@ConfigSection
public final class PrismSection implements ValidatedSection {

	@ConfigKey(comment = "Enter your Prism API address, for example https://prism.fascinated.cc/api.")
	@Required(message = "Enter the Prism API address, for example https://prism.fascinated.cc/api.")
	public String url = "https://prism.fascinated.cc/api";

	@ConfigKey(comment = "Enter a secret key for your project. Keep it private.")
	@Required(message = "Enter the secret key for this project.")
	public String apiKey = "";

	@Override
	public void validate(List<PluginFault> faults) {
		if (url.isEmpty()) {
			return;
		}
		URI uri;
		try {
			uri = new URI(url);
		} catch (URISyntaxException syntaxFailure) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, "prism.url", "The Prism API address is not a valid URL."));
			return;
		}
		boolean httpScheme = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
		boolean usable = uri.isAbsolute() && httpScheme && uri.getHost() != null
			&& uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null;
		if (!usable) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, "prism.url",
				"The Prism API address must be an absolute http or https address with no user name, query or fragment."));
			return;
		}
		url = url.replaceAll("/+$", "");
	}
}
