package cc.fascinated.prism.common.geo;

import cc.fascinated.prism.common.security.SecretMask;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Geography settings, bound from {@code prism.geo}.
 *
 * @param enabled    whether countries are resolved and the database is downloaded
 * @param directory  folder that holds the country database; shared by every instance
 * @param accountId  MaxMind account id sent with the license key
 * @param licenseKey MaxMind license key, or empty when none is set
 */
@ConfigurationProperties("prism.geo")
public record GeoProperties(@DefaultValue("true") boolean enabled,
	@DefaultValue("/var/lib/prism/geo") Path directory,
	String accountId,
	String licenseKey) {

	/**
	 * Hides the license key, so a logged or printed settings object never exposes it.
	 *
	 * @return the settings with the license key replaced by a marker
	 */
	@Override
	public String toString() {
		return "GeoProperties[enabled=" + enabled + ", directory=" + directory + ", accountId=" + accountId
			+ ", licenseKey=" + SecretMask.describe(licenseKey) + "]";
	}

	/**
	 * Whether a license key is configured.
	 *
	 * @return {@code true} when the license key is neither null nor blank
	 */
	public boolean hasLicenseKey() {
		return licenseKey != null && !licenseKey.isBlank();
	}
}
