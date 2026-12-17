package cc.fascinated.prism.common.validation;

import java.util.Locale;
import java.util.Optional;

/**
 * Normalises DNS host names, the form join domains and the ingest {@code DNS} format share. A host is stored lowercase
 * without its trailing dot, so one domain always has one key.
 */
public final class DomainNames {

	/** The longest host name DNS allows, without the trailing dot. */
	public static final int MAX_LENGTH = 253;

	private static final int MAX_LABEL_LENGTH = 63;

	/**
	 * Lowercases a host name and drops one trailing dot. Ports, paths, userinfo, IP literals and anything outside the
	 * letter-digit-hyphen labels are refused, so a forwarded address or a payload can never be stored as a host.
	 *
	 * @param value the raw host name
	 * @return the normalised host, or empty when the value is not a host name
	 */
	public static Optional<String> normalize(String value) {
		String host = value.toLowerCase(Locale.ROOT);
		if (host.endsWith(".")) {
			host = host.substring(0, host.length() - 1);
		}
		if (host.isEmpty() || host.length() > MAX_LENGTH) {
			return Optional.empty();
		}
		String[] labels = host.split("\\.", -1);
		for (String label : labels) {
			if (label.isEmpty() || label.length() > MAX_LABEL_LENGTH || label.charAt(0) == '-'
				|| label.charAt(label.length() - 1) == '-') {
				return Optional.empty();
			}
			for (int index = 0; index < label.length(); index++) {
				char character = label.charAt(index);
				boolean allowed = (character >= 'a' && character <= 'z') || (character >= '0' && character <= '9')
					|| character == '-';
				if (!allowed) {
					return Optional.empty();
				}
			}
		}
		return labels[labels.length - 1].chars().allMatch(Character::isDigit) ? Optional.empty() : Optional.of(host);
	}
}
