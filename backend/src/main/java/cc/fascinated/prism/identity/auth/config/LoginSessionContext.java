package cc.fascinated.prism.identity.auth.config;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.UUID;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;

/**
 * Builds the security context of a login and stores it in the session as 17 bytes (an admin flag and the user id)
 * instead of a Java-serialised object graph. Every request loads the session attribute, so decoding it must cost
 * next to nothing; the serialised form was about 1.3 kB and needed an {@code ObjectInputStream} per request.
 */
public final class LoginSessionContext {

	private static final List<GrantedAuthority> ADMIN_AUTHORITIES = List.of(new SimpleGrantedAuthority("ROLE_ADMIN"));
	private static final List<GrantedAuthority> USER_AUTHORITIES = List.of(new SimpleGrantedAuthority("ROLE_USER"));
	private static final int ENCODED_LENGTH = 1 + 2 * Long.BYTES;

	private LoginSessionContext() {
	}

	/**
	 * Creates the context of a signed-in user.
	 *
	 * @param userId the user
	 * @param admin whether the user has the instance-level ADMIN role
	 * @return a context holding an authenticated token whose principal is an {@link AuthenticatedUser}
	 */
	public static SecurityContext create(UUID userId, boolean admin) {
		Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
			new AuthenticatedUser(userId, admin), null, admin ? ADMIN_AUTHORITIES : USER_AUTHORITIES);
		return new SecurityContextImpl(authentication);
	}

	/**
	 * Encodes a context made by {@link #create}.
	 *
	 * @param context the context to store
	 * @return the bytes {@link #decode} turns back into an equal context
	 * @throws IllegalArgumentException when the context does not hold an {@link AuthenticatedUser}
	 */
	static byte[] encode(SecurityContext context) {
		if (context.getAuthentication() == null
			|| !(context.getAuthentication().getPrincipal() instanceof AuthenticatedUser user)) {
			throw new IllegalArgumentException("Only the context of a signed-in user can be stored in a session");
		}
		return ByteBuffer.allocate(ENCODED_LENGTH).put((byte) (user.admin() ? 1 : 0))
			.putLong(user.id().getMostSignificantBits()).putLong(user.id().getLeastSignificantBits()).array();
	}

	/**
	 * Decodes bytes written by {@link #encode}.
	 *
	 * @param bytes the stored attribute
	 * @return the context of the stored user
	 * @throws IllegalArgumentException when the bytes are not in the stored format
	 */
	static SecurityContext decode(byte[] bytes) {
		if (bytes.length != ENCODED_LENGTH) {
			throw new IllegalArgumentException("Unreadable session context of " + bytes.length + " bytes");
		}
		ByteBuffer buffer = ByteBuffer.wrap(bytes);
		boolean admin = buffer.get() == 1;
		return create(new UUID(buffer.getLong(), buffer.getLong()), admin);
	}
}
