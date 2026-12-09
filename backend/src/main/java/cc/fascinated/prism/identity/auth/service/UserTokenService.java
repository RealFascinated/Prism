package cc.fascinated.prism.identity.auth.service;

import cc.fascinated.prism.identity.auth.model.UserTokenKind;
import cc.fascinated.prism.identity.auth.model.UserTokenRow;
import cc.fascinated.prism.identity.auth.repository.UserTokenRepository;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.common.security.SecureTokens;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues and redeems the emailed single-use tokens. A token is 256 random bits, only its SHA-256 is stored, and
 * issuing a new one removes the user's earlier tokens of the same kind.
 */
@Service
public class UserTokenService {

	private final UserTokenRepository userTokenRepository;
	private final Clock clock;

	public UserTokenService(UserTokenRepository userTokenRepository, Clock clock) {
		this.userTokenRepository = userTokenRepository;
		this.clock = clock;
	}

	/**
	 * Creates a token for the user and invalidates their earlier ones of the same kind.
	 *
	 * @param userId the user the token belongs to
	 * @param kind what the token is for, which also sets its lifetime
	 * @return the raw token, to be emailed; it cannot be recovered later
	 */
	@Transactional
	public String issue(UUID userId, UserTokenKind kind) {
		userTokenRepository.deleteAllOfUser(userId, kind);
		String token = SecureTokens.generate();
		userTokenRepository.save(new UserTokenRow(userId, kind, HashUtils.sha256(token), clock.instant()));
		return token;
	}

	/**
	 * Checks a token without using it up, for flows where a failed step must not burn it.
	 *
	 * @param token the raw token
	 * @param kind what the caller expects it to be for
	 * @return the id of the user the token belongs to
	 * @throws ApiException 400 {@code invalid_token} when it is unknown, of another kind, used or expired
	 */
	@Transactional(readOnly = true)
	public UUID peek(String token, UserTokenKind kind) {
		Instant now = clock.instant();
		return userTokenRepository.findByHashAndKind(HashUtils.sha256(token), kind)
			.filter((found) -> found.getUsedAt() == null && !found.isExpiredAt(now))
			.map(UserTokenRow::getUserId)
			.orElseThrow(UserTokenService::invalidToken);
	}

	/**
	 * Uses up a token.
	 *
	 * @param token the raw token from the link
	 * @param kind what the caller expects it to be for
	 * @return the id of the user the token belongs to
	 * @throws ApiException 400 {@code invalid_token} when it is unknown, of another kind or already used, or 410
	 * {@code token_expired} when it ran out
	 */
	@Transactional
	public UUID redeem(String token, UserTokenKind kind) {
		Instant now = clock.instant();
		UserTokenRow row = userTokenRepository.findByHashAndKind(HashUtils.sha256(token), kind)
			.filter((found) -> found.getUsedAt() == null)
			.orElseThrow(UserTokenService::invalidToken);
		if (row.isExpiredAt(now)) {
			throw new ApiException(HttpStatus.GONE, "token_expired", "This link has expired. Request a new one.");
		}
		if (userTokenRepository.markUsed(row.getId(), now) == 0) {
			throw invalidToken();
		}
		return row.getUserId();
	}

	private static ApiException invalidToken() {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_token", "This link is not valid");
	}
}
