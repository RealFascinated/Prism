package cc.fascinated.prism.common.geo;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Whether countries can be resolved right now, and why not.
 */
public enum GeoAvailability {
	DISABLED("disabled"),
	LICENSE_KEY_MISSING("license key missing"),
	NOT_DOWNLOADED("not downloaded"),
	AVAILABLE("available"),
	EXPIRED("expired");

	private final String label;

	GeoAvailability(String label) {
		this.label = label;
	}

	/**
	 * The text shown to administrators.
	 *
	 * @return the label
	 */
	@JsonValue
	public String label() {
		return label;
	}
}
