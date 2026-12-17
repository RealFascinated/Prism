package cc.fascinated.prism.client;

/**
 * The address of a player, sent once with a {@code network.join} event so the server can resolve the player's country.
 *
 * <p>The server reads the address and never stores or returns it, and it accepts the address only from SECRET keys.
 * The value is hidden everywhere else: {@link #toString()} prints a placeholder, and equality is identity, so the
 * address never leaks through logs, error messages or a comparison. It is only written into the event body on the wire.
 */
public final class ClientIp {

	private static final int MAX_ADDRESS_LENGTH = 45;

	private final String address;

	/**
	 * Wraps a player address. The address is never echoed in the exception, so a bad value cannot leak through an error.
	 *
	 * @param address the IPv4 or IPv6 address literal, without port or zone; not blank and at most 45 characters
	 * @throws IllegalArgumentException when the address is blank or too long
	 */
	public ClientIp(String address) {
		if (address == null || address.isBlank()) {
			throw new IllegalArgumentException("client address must not be blank");
		}
		if (address.length() > MAX_ADDRESS_LENGTH) {
			throw new IllegalArgumentException("client address must be at most " + MAX_ADDRESS_LENGTH + " characters");
		}
		this.address = address;
	}

	/**
	 * Returns the address for the request body. Only the client's own serialisation calls this.
	 *
	 * @return the address as given
	 */
	String reveal() {
		return address;
	}

	/**
	 * Hides the address, so logging or printing a queued event never shows it.
	 *
	 * @return a placeholder that does not contain the address
	 */
	@Override
	public String toString() {
		return "ClientIp[redacted]";
	}
}
