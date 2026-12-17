package cc.fascinated.prism.identity.token.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.token.model.AccessTokenPrincipal;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccessTokenScopeChecksTests {

	@Test
	void scopeAndProjectChecksRefuseWhatTheTokenWasNotGranted() {
		UUID userId = UUID.randomUUID();
		UUID projectId = UUID.randomUUID();
		UUID otherProjectId = UUID.randomUUID();
		AccessTokenPrincipal readOnly = new AccessTokenPrincipal(UUID.randomUUID(), userId, "t",
			Set.of(AccessTokenScope.DASHBOARDS_READ), Set.of(projectId));
		AccessTokenPrincipal writer = new AccessTokenPrincipal(UUID.randomUUID(), userId, "t",
			Set.of(AccessTokenScope.DASHBOARDS_WRITE), null);

		AccessTokenService.requireScope(readOnly, AccessTokenScope.DASHBOARDS_READ);
		AccessTokenService.requireScope(writer, AccessTokenScope.DASHBOARDS_READ);
		AccessTokenService.requireScope(writer, AccessTokenScope.DASHBOARDS_WRITE);
		assertRefused(() -> AccessTokenService.requireScope(readOnly, AccessTokenScope.DASHBOARDS_WRITE), 403,
			"insufficient_scope");
		AccessTokenService.requireProjectAllowed(readOnly, projectId);
		AccessTokenService.requireProjectAllowed(writer, otherProjectId);
		assertRefused(() -> AccessTokenService.requireProjectAllowed(readOnly, otherProjectId), 403,
			"project_not_allowed");
	}

	private static void assertRefused(Runnable action, int status, String code) {
		assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, (exception) -> {
			assertThat(exception.getStatus().value()).isEqualTo(status);
			assertThat(exception.getCode()).isEqualTo(code);
		});
	}
}
