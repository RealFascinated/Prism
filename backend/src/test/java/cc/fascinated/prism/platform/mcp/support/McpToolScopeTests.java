package cc.fascinated.prism.platform.mcp.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.token.model.AccessTokenPrincipal;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

class McpToolScopeTests {

	static class ScopedTools {

		@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
		@McpTool(name = "read_tool", description = "Reads.")
		public String read(McpTransportContext context) {
			return "read";
		}

		@RequiresScope(AccessTokenScope.DASHBOARDS_WRITE)
		@McpTool(name = "write_tool", description = "Writes.")
		public String write(McpTransportContext context) {
			return "write";
		}
	}

	static class UnscopedTool {

		@McpTool(name = "unscoped_tool", description = "Forgot the scope.")
		public String run(McpTransportContext context) {
			return "run";
		}
	}

	private static McpTransportContext contextWith(AccessTokenScope... scopes) {
		return McpTransportContext.create(Map.of(McpAuth.PRINCIPAL_KEY,
			new AccessTokenPrincipal(UUID.randomUUID(), UUID.randomUUID(), "test", Set.of(scopes), null)));
	}

	private static DefaultListableBeanFactory beans(Object... beans) {
		DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
		for (int i = 0; i < beans.length; i++) {
			factory.registerSingleton("bean" + i, beans[i]);
		}
		return factory;
	}

	@Test
	void startupFailsForAToolWithoutARequiredScope() {
		assertThatThrownBy(() -> new McpToolVisibility(beans(new UnscopedTool())))
			.isInstanceOf(IllegalStateException.class).hasMessageContaining("unscoped_tool")
			.hasMessageContaining("@RequiresScope");
	}

	@Test
	void readTokenDoesNotSeeWriteTools() {
		McpToolVisibility visibility = new McpToolVisibility(beans(new ScopedTools()));

		McpTransportContext read = contextWith(AccessTokenScope.DASHBOARDS_READ);
		assertThat(visibility.isVisible(read, "read_tool")).isTrue();
		assertThat(visibility.isVisible(read, "write_tool")).isFalse();
	}

	@Test
	void writeTokenSeesReadAndWriteTools() {
		McpToolVisibility visibility = new McpToolVisibility(beans(new ScopedTools()));

		McpTransportContext write = contextWith(AccessTokenScope.DASHBOARDS_WRITE);
		assertThat(visibility.isVisible(write, "read_tool")).isTrue();
		assertThat(visibility.isVisible(write, "write_tool")).isTrue();
	}

	@Test
	void callersWithoutAPrincipalSeeNothing() {
		McpToolVisibility visibility = new McpToolVisibility(beans(new ScopedTools()));

		assertThat(visibility.isVisible(McpTransportContext.EMPTY, "read_tool")).isFalse();
	}

	@Test
	void callingAToolWithoutItsScopeIsRefused() {
		ScopedTools proxied = (ScopedTools) new McpScopeEnforcement()
			.postProcessAfterInitialization(new ScopedTools(), "scopedTools");
		McpTransportContext read = contextWith(AccessTokenScope.DASHBOARDS_READ);

		assertThat(proxied.read(read)).isEqualTo("read");
		assertThatThrownBy(() -> proxied.write(read)).isInstanceOfSatisfying(ApiException.class,
			(exception) -> assertThat(exception.getCode()).isEqualTo("insufficient_scope"));
	}
}
