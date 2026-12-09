package cc.fascinated.prism.identity.auth.service;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.user.UserRole;
import cc.fascinated.prism.identity.user.UserRow;
import cc.fascinated.prism.identity.user.UserService;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The first-run flow that creates the instance admin while the users table is empty.
 */
@Service
public class SetupService {

	private final UserService userService;
	private final PasswordEncoder passwordEncoder;

	public SetupService(UserService userService, PasswordEncoder passwordEncoder) {
		this.userService = userService;
		this.passwordEncoder = passwordEncoder;
	}

	public boolean isSetupRequired() {
		return !userService.hasAnyUser();
	}

	/**
	 * Creates the first user as a verified ADMIN. The advisory lock serialises concurrent attempts, so the
	 * emptiness check and the insert behave as one step and exactly one caller wins.
	 *
	 * @param email the admin's email
	 * @param password the admin's password
	 * @param displayName the admin's display name
	 * @return the created user
	 * @throws ApiException 409 {@code setup_completed} when a user already exists
	 */
	@Transactional
	public UserRow setup(String email, String password, String displayName) {
		userService.lockUserCreation();
		if (userService.hasAnyUser()) {
			throw new ApiException(HttpStatus.CONFLICT, "setup_completed", "Setup has already been completed");
		}
		return userService.createVerified(email.strip(), passwordEncoder.encode(password), displayName.strip(),
			UserRole.ADMIN);
	}
}
