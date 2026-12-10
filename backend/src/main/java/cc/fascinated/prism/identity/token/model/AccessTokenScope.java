package cc.fascinated.prism.identity.token.model;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Optional;

/**
 * What an access token may do. Write includes read.
 */
public enum AccessTokenScope {

	DASHBOARDS_READ("dashboards:read"),
	DASHBOARDS_WRITE("dashboards:write");

	private final String value;

	AccessTokenScope(String value) {
		this.value = value;
	}

	@JsonValue
	public String value() {
		return value;
	}

	/**
	 * Whether holding this scope allows an action that requires another.
	 *
	 * @param required the scope the action needs
	 * @return {@code true} for the same scope, or for write when read is required
	 */
	public boolean permits(AccessTokenScope required) {
		return this == required || (this == DASHBOARDS_WRITE && required == DASHBOARDS_READ);
	}

	/**
	 * Looks a scope up by its stored value.
	 *
	 * @param value the stored text, for example {@code dashboards:read}
	 * @return the scope, or empty when the value is unknown
	 */
	public static Optional<AccessTokenScope> fromValue(String value) {
		return Arrays.stream(values()).filter((scope) -> scope.value.equals(value)).findFirst();
	}
}
