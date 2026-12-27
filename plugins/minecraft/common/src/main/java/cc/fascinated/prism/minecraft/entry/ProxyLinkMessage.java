package cc.fascinated.prism.minecraft.entry;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * What a proxy tells a backend about itself. It is signed with the project API key, so a backend that cannot verify its
 * proxy otherwise can tell the message from one a client made up.
 *
 * @param proxyServerId the proxy's server ID
 * @param backendName the name the proxy routes the backend under
 * @param signature the HMAC-SHA256 of the other two fields, as lowercase hex
 */
public record ProxyLinkMessage(UUID proxyServerId, String backendName, String signature) {

	public static final String CHANNEL = "prism:link";

	private static final int MAX_BACKEND_NAME_LENGTH = 64;
	private static final String MAC_ALGORITHM = "HmacSHA256";
	private static final Pattern SIGNATURE_FORMAT = Pattern.compile("[0-9a-f]{64}");

	/**
	 * Creates a link signed with the proxy's key.
	 *
	 * @param proxyServerId the proxy's server ID
	 * @param backendName the name the proxy routes the backend under
	 * @param apiKey the project API key, not empty
	 * @return the signed link
	 */
	public static ProxyLinkMessage signed(UUID proxyServerId, String backendName, String apiKey) {
		return new ProxyLinkMessage(proxyServerId, backendName, sign(proxyServerId, backendName, apiKey));
	}

	/**
	 * Checks the signature in constant time.
	 *
	 * @param apiKey the project API key of the receiving server, not empty
	 * @return true when the link was signed with this key and its fields are unchanged
	 */
	public boolean signedWith(String apiKey) {
		return MessageDigest.isEqual(signature.getBytes(StandardCharsets.UTF_8),
			sign(proxyServerId, backendName, apiKey).getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Encodes the proxy ID, the backend name and the signature, each as a Java modified UTF-8 string with its length prefix.
	 *
	 * @return the message body
	 */
	public byte[] encode() {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream output = new DataOutputStream(bytes)) {
			output.writeUTF(proxyServerId.toString());
			output.writeUTF(backendName);
			output.writeUTF(signature);
		} catch (IOException failure) {
			throw new UncheckedIOException(failure);
		}
		return bytes.toByteArray();
	}

	/**
	 * Accepts the link only when all fields use their canonical wire format and no extra data follows them.
	 *
	 * @param message the message body
	 * @return the decoded link with its signature still unchecked, or null when it is malformed
	 */
	public static ProxyLinkMessage decode(byte[] message) {
		try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(message))) {
			String proxyServerId = input.readUTF();
			String backendName = input.readUTF();
			String signature = input.readUTF();
			UUID parsedProxyId = UUID.fromString(proxyServerId);
			if (input.available() != 0 || !parsedProxyId.toString().equals(proxyServerId) || !validBackendName(backendName)
				|| !SIGNATURE_FORMAT.matcher(signature).matches()) {
				return null;
			}
			return new ProxyLinkMessage(parsedProxyId, backendName, signature);
		} catch (IOException | IllegalArgumentException malformed) {
			return null;
		}
	}

	public static boolean validBackendName(String backendName) {
		return !backendName.isBlank()
			&& backendName.codePointCount(0, backendName.length()) <= MAX_BACKEND_NAME_LENGTH
			&& backendName.codePoints().noneMatch(Character::isISOControl);
	}

	private static String sign(UUID proxyServerId, String backendName, String apiKey) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream output = new DataOutputStream(bytes)) {
			output.writeUTF(CHANNEL);
			output.writeUTF(proxyServerId.toString());
			output.writeUTF(backendName);
			Mac mac = Mac.getInstance(MAC_ALGORITHM);
			mac.init(new SecretKeySpec(apiKey.getBytes(StandardCharsets.UTF_8), MAC_ALGORITHM));
			return HexFormat.of().formatHex(mac.doFinal(bytes.toByteArray()));
		} catch (IOException failure) {
			throw new UncheckedIOException(failure);
		} catch (GeneralSecurityException unavailable) {
			throw new IllegalStateException(unavailable);
		}
	}
}
