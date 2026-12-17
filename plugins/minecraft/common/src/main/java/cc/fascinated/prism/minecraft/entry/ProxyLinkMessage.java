package cc.fascinated.prism.minecraft.entry;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

public record ProxyLinkMessage(UUID proxyServerId, String backendName) {

	public static final String CHANNEL = "prism:link";

	private static final int MAX_BACKEND_NAME_LENGTH = 64;

	/**
	 * Encodes the proxy ID followed by the backend name, each as a Java modified UTF-8 string with its length prefix.
	 *
	 * @return the message body
	 */
	public byte[] encode() {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream output = new DataOutputStream(bytes)) {
			output.writeUTF(proxyServerId.toString());
			output.writeUTF(backendName);
		} catch (IOException failure) {
			throw new UncheckedIOException(failure);
		}
		return bytes.toByteArray();
	}

	/**
	 * Accepts the link only when both fields use their canonical wire format and no extra data follows them.
	 *
	 * @param message the message body
	 * @return the decoded link, or null when it is malformed
	 */
	public static ProxyLinkMessage decode(byte[] message) {
		try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(message))) {
			String proxyServerId = input.readUTF();
			String backendName = input.readUTF();
			UUID parsedProxyId = UUID.fromString(proxyServerId);
			if (input.available() != 0 || !parsedProxyId.toString().equals(proxyServerId) || !validBackendName(backendName)) {
				return null;
			}
			return new ProxyLinkMessage(parsedProxyId, backendName);
		} catch (IOException | IllegalArgumentException malformed) {
			return null;
		}
	}

	public static boolean validBackendName(String backendName) {
		return !backendName.isBlank()
			&& backendName.codePointCount(0, backendName.length()) <= MAX_BACKEND_NAME_LENGTH
			&& backendName.codePoints().noneMatch(Character::isISOControl);
	}
}
