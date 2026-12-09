package cc.fascinated.prism.common.security;

import cc.fascinated.prism.common.exception.ApiException;
import java.io.Serializable;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticatedPrincipal;

/**
 * The signed-in user as stored in the session. It carries only what authorization needs; profile data is read from
 * the database so it is never stale.
 *
 * @param id the user id
 * @param admin whether the user has the instance-level ADMIN role
 */
public record AuthenticatedUser(UUID id, boolean admin) implements AuthenticatedPrincipal, Serializable {

	/**
	 * Returns the id as the principal name, which Spring Session indexes so a user's sessions can be found.
	 */
	@Override
	public String getName() {
		return id.toString();
	}

	/**
	 * Guards instance-admin-only operations.
	 *
	 * @throws ApiException 403 {@code forbidden} when the user is not an instance admin
	 */
	public void requireAdmin() {
		if (!admin) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Only administrators can do this");
		}
	}
}
