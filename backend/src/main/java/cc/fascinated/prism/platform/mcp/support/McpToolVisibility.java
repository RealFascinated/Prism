package cc.fascinated.prism.platform.mcp.support;

import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpServer;
import java.util.HashMap;
import java.util.Map;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ReflectionUtils;

/**
 * Hides tools from {@code tools/list} when the caller's token lacks their scope, so a client only sees what it can
 * use. Calling a hidden tool is still refused by {@link McpScopeEnforcement}. The constructor doubles as the startup
 * check that every tool declares {@link RequiresScope}.
 */
public class McpToolVisibility implements McpServerCustomizer<McpServer.StatelessSyncSpecification> {

	private final Map<String, AccessTokenScope> scopesByTool = new HashMap<>();

	/**
	 * Collects the scope of every tool in the context.
	 *
	 * @param beans the bean factory to scan for {@link McpTool} methods
	 * @throws IllegalStateException when a tool has no {@link RequiresScope}, so a new tool cannot ship without one
	 */
	public McpToolVisibility(ListableBeanFactory beans) {
		for (String beanName : beans.getBeanNamesForType(Object.class)) {
			Class<?> type = beans.getType(beanName);
			if (type == null) {
				continue;
			}
			ReflectionUtils.doWithMethods(type, (method) -> {
				McpTool tool = AnnotatedElementUtils.findMergedAnnotation(method, McpTool.class);
				if (tool == null) {
					return;
				}
				RequiresScope scope = AnnotatedElementUtils.findMergedAnnotation(method, RequiresScope.class);
				if (scope == null) {
					throw new IllegalStateException("MCP tool " + tool.name() + " must declare @RequiresScope");
				}
				scopesByTool.put(tool.name(), scope.value());
			});
		}
	}

	@Override
	public void customize(McpServer.StatelessSyncSpecification specification) {
		specification.addToolFilter((context, tool) -> isVisible(context, tool.name()));
	}

	boolean isVisible(McpTransportContext context, String toolName) {
		AccessTokenScope required = scopesByTool.get(toolName);
		return required != null && McpAuth.find(context)
			.map((principal) -> principal.scopes().stream().anyMatch((granted) -> granted.permits(required)))
			.orElse(false);
	}
}
