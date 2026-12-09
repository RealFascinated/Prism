package cc.fascinated.prism.identity.auth.service;

import cc.fascinated.prism.identity.auth.model.RecoveryCodeRow;
import cc.fascinated.prism.identity.auth.repository.RecoveryCodeRepository;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single-use recovery codes for a user who lost their authenticator. A code is 10 characters from an alphabet
 * without look-alike characters, shown as {@code xxxxx-xxxxx}, and stored only as an Argon2id hash: with about 50
 * bits of entropy a fast hash would not survive a database leak.
 */
@Service
public class RecoveryCodeService {

	public static final int CODES_PER_SET = 10;

	private static final String ALPHABET = "23456789abcdefghjkmnpqrstuvwxyz";
	private static final int HALF_LENGTH = 5;

	private final SecureRandom random = new SecureRandom();
	private final RecoveryCodeRepository recoveryCodeRepository;
	private final PasswordEncoder passwordEncoder;
	private final Clock clock;

	public RecoveryCodeService(RecoveryCodeRepository recoveryCodeRepository, PasswordEncoder passwordEncoder,
		Clock clock) {
		this.recoveryCodeRepository = recoveryCodeRepository;
		this.passwordEncoder = passwordEncoder;
		this.clock = clock;
	}

	/**
	 * Replaces all of a user's recovery codes with a new set.
	 *
	 * @param userId the user
	 * @return the new codes in display form; they cannot be read again later
	 */
	@Transactional
	public List<String> replaceAll(UUID userId) {
		recoveryCodeRepository.deleteAllOfUser(userId);
		Instant now = clock.instant();
		List<String> codes = new ArrayList<>(CODES_PER_SET);
		for (int i = 0; i < CODES_PER_SET; i++) {
			String normalized = randomCode();
			recoveryCodeRepository.save(new RecoveryCodeRow(userId, passwordEncoder.encode(normalized), now));
			codes.add(normalized.substring(0, HALF_LENGTH) + "-" + normalized.substring(HALF_LENGTH));
		}
		return codes;
	}

	/**
	 * Spends a recovery code.
	 *
	 * @param userId the user
	 * @param code the submitted code, in any letter case, with or without the hyphen
	 * @return {@code true} when it matched an unused code, which is now used up
	 */
	@Transactional
	public boolean consume(UUID userId, String code) {
		String normalized = normalize(code);
		if (normalized.length() != HALF_LENGTH * 2) {
			return false;
		}
		Instant now = clock.instant();
		for (RecoveryCodeRow row : recoveryCodeRepository.findUnused(userId)) {
			if (passwordEncoder.matches(normalized, row.getCodeHash())) {
				return recoveryCodeRepository.markUsed(row.getId(), now) == 1;
			}
		}
		return false;
	}

	public long remaining(UUID userId) {
		return recoveryCodeRepository.countUnused(userId);
	}

	/**
	 * Deletes every recovery code of a user.
	 *
	 * @param userId the user
	 */
	@Transactional
	public void deleteAll(UUID userId) {
		recoveryCodeRepository.deleteAllOfUser(userId);
	}

	private String randomCode() {
		StringBuilder code = new StringBuilder(HALF_LENGTH * 2);
		for (int i = 0; i < HALF_LENGTH * 2; i++) {
			code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
		}
		return code.toString();
	}

	private static String normalize(String code) {
		return code.replace("-", "").replace(" ", "").toLowerCase(Locale.ROOT);
	}
}
