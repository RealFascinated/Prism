package cc.fascinated.prism.platform.mcp.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.identity.token.model.AccessTokenPrincipal;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpToolError;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpError;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.ai.mcp.annotation.McpResource;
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

	static class ScopedResources {

		@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
		@McpResource(name = "doc", uri = "test://doc")
		public String doc(McpTransportContext context) {
			return "doc";
		}

		@RequiresScope(AccessTokenScope.DASHBOARDS_WRITE)
		@McpPrompt(name = "write_prompt")
		public String prompt(McpTransportContext context) {
			return "prompt";
		}
	}

	static class UnscopedResource {

		@McpResource(name = "doc", uri = "test://doc")
		public String doc(McpTransportContext context) {
			return "doc";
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

	static Stream<Arguments> unscopedBeans() {
		return Stream.of(Arguments.of(new UnscopedTool()), Arguments.of(new UnscopedResource()));
	}

	@ParameterizedTest
	@MethodSource("unscopedBeans")
	void startupFailsForAToolOrResourceWithoutARequiredScope(Object unscopedBean) {
		assertThatThrownBy(() -> new McpToolVisibility(beans(unscopedBean)))
			.isInstanceOf(IllegalStateException.class).hasMessageContaining("@RequiresScope");
	}

	@Test
	void toolVisibilityFollowsTheTokensScopes() {
		McpToolVisibility visibility = new McpToolVisibility(beans(new ScopedTools()));
		McpTransportContext read = contextWith(AccessTokenScope.DASHBOARDS_READ);
		McpTransportContext write = contextWith(AccessTokenScope.DASHBOARDS_WRITE);

		assertThat(visibility.isVisible(read, "read_tool")).isTrue();
		assertThat(visibility.isVisible(read, "write_tool")).isFalse();
		assertThat(visibility.isVisible(write, "read_tool")).isTrue();
		assertThat(visibility.isVisible(write, "write_tool")).isTrue();
		assertThat(visibility.isVisible(McpTransportContext.EMPTY, "read_tool")).isFalse();
	}

	@Test
	void callsWithoutTheRequiredScopeAreRefused() {
		McpTransportContext read = contextWith(AccessTokenScope.DASHBOARDS_READ);

		ScopedTools tools = (ScopedTools) new McpScopeEnforcement()
			.postProcessAfterInitialization(new ScopedTools(), "scopedTools");
		assertThat(tools.read(read)).isEqualTo("read");
		assertThatThrownBy(() -> tools.write(read)).isInstanceOfSatisfying(McpToolError.class,
			(exception) -> assertThat(exception.getMessage()).contains("\"code\":\"insufficient_scope\""));

		ScopedResources resources = (ScopedResources) new McpScopeEnforcement()
			.postProcessAfterInitialization(new ScopedResources(), "scopedResources");
		assertThat(resources.doc(read)).isEqualTo("doc");
		assertThatThrownBy(() -> resources.prompt(read)).isInstanceOf(McpError.class);
		assertThatThrownBy(() -> resources.doc(contextWith())).isInstanceOf(McpError.class);
		assertThatThrownBy(() -> resources.doc(McpTransportContext.EMPTY)).isInstanceOf(McpError.class);
	}
}
