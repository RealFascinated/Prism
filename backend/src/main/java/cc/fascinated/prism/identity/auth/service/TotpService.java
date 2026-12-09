package cc.fascinated.prism.identity.auth.service;

import cc.fascinated.prism.identity.user.UserRow;
import cc.fascinated.prism.identity.user.UserService;
import com.bastiaanjansen.otp.SecretGenerator;
import com.bastiaanjansen.otp.TOTPGenerator;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import org.springframework.stereotype.Service;

/**
 * TOTP secrets and code checking (RFC 6238: SHA-1, 6 digits, 30-second steps) on top of otp-java. The library's own
 * verification compares codes with {@code String.equals} and its counter storage cannot report a replay atomically,
 * so codes are generated with the library and compared in constant time here, and replay protection is the
 * conditional update on {@code users.totp_last_counter}.
 */
@Service
public class TotpService {

	private static final String ISSUER = "Prism";
	private static final long STEP_SECONDS = 30;
	private static final int WINDOW_STEPS = 1;

	private final TotpSecretCipher cipher;
	private final UserService userService;
	private final Clock clock;

	public TotpService(TotpSecretCipher cipher, UserService userService, Clock clock) {
		this.cipher = cipher;
		this.userService = userService;
		this.clock = clock;
	}

	/**
	 * Creates a random 160-bit secret.
	 *
	 * @return the secret in Base32, as authenticator apps expect it
	 */
	public String newSecret() {
		return new String(SecretGenerator.generate(), StandardCharsets.UTF_8);
	}

	public byte[] encrypt(UserRow user, String secret) {
		return cipher.encrypt(user.getId(), secret);
	}

	/**
	 * Builds the {@code otpauth://} link that authenticator apps scan or open.
	 *
	 * @param user the account shown in the app
	 * @param secret the Base32 secret
	 * @return the enrolment URI
	 */
	public String otpauthUri(UserRow user, String secret) {
		try {
			return generator(secret).getURI(ISSUER, user.getEmail()).toString();
		} catch (URISyntaxException exception) {
			throw new IllegalStateException("Could not build the otpauth URI", exception);
		}
	}

	/**
	 * Checks a code against the user's stored secret, allowing one step either side of now, and spends its time
	 * step so the same code cannot be used again.
	 *
	 * @param user the user whose secret is checked, whether or not 2FA is active yet
	 * @param code the submitted six digits
	 * @return {@code true} when the code is right and was not used before
	 */
	public boolean verifyAndConsume(UserRow user, String code) {
		if (user.getTotpSecretEncrypted() == null || code == null) {
			return false;
		}
		TOTPGenerator generator = generator(cipher.decrypt(user.getId(), user.getTotpSecretEncrypted()));
		byte[] submitted = code.strip().getBytes(StandardCharsets.UTF_8);
		long currentStep = clock.instant().getEpochSecond() / STEP_SECONDS;
		long matchedStep = -1;
		for (long step = currentStep - WINDOW_STEPS; step <= currentStep + WINDOW_STEPS; step++) {
			byte[] expected = generator.at(step * STEP_SECONDS).getBytes(StandardCharsets.UTF_8);
			if (MessageDigest.isEqual(expected, submitted)) {
				matchedStep = step;
			}
		}
		return matchedStep >= 0 && userService.advanceTotpCounter(user.getId(), matchedStep);
	}

	private static TOTPGenerator generator(String secret) {
		return new TOTPGenerator.Builder(secret).build();
	}
}
