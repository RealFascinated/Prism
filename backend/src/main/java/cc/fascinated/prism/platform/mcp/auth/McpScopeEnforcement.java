package cc.fascinated.prism.platform.mcp.auth;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.token.service.AccessTokenService;
import cc.fascinated.prism.platform.mcp.support.McpToolError;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import java.util.Arrays;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ReflectionUtils;

/**
 * Enforces {@link RequiresScope} on every bean with an {@link McpTool}, {@link McpResource} or {@link McpPrompt}
 * method by wrapping it in a proxy that checks the caller's token before the method runs, so a method cannot forget
 * the check and the annotation is the only source of truth. The same proxy reports every {@link ApiException} a tool throws as a {@link McpToolError}, so each error
 * a model sees carries the stable code. Resources and prompts get it as a JSON-RPC error with the same JSON body,
 * since the framework would otherwise blank their message.
 */
public class McpScopeEnforcement implements BeanPostProcessor {

	@Override
	public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
		if (!hasToolMethod(bean.getClass())) {
			return bean;
		}
		ProxyFactory proxyFactory = new ProxyFactory(bean);
		proxyFactory.setProxyTargetClass(true);
		proxyFactory.addAdvice((MethodInterceptor) (invocation) -> {
			try {
				RequiresScope scope = AnnotatedElementUtils.findMergedAnnotation(invocation.getMethod(),
					RequiresScope.class);
				if (scope != null) {
					McpTransportContext context = Arrays.stream(invocation.getArguments())
						.filter(McpTransportContext.class::isInstance).map(McpTransportContext.class::cast)
						.findFirst().orElse(null);
					AccessTokenService.requireScope(McpAuth.require(context), scope.value());
				}
				return invocation.proceed();
			} catch (ApiException exception) {
				McpToolError error = McpToolError.of(exception);
				if (AnnotatedElementUtils.hasAnnotation(invocation.getMethod(), McpTool.class)) {
					throw error;
				}
				throw McpError.builder(ErrorCodes.INVALID_PARAMS).message(error.getMessage()).build();
			}
		});
		return proxyFactory.getProxy();
	}

	private static boolean hasToolMethod(Class<?> type) {
		boolean[] found = {false};
		ReflectionUtils.doWithMethods(type, (method) -> found[0] = true,
			(method) -> AnnotatedElementUtils.hasAnnotation(method, McpTool.class)
				|| AnnotatedElementUtils.hasAnnotation(method, McpResource.class)
				|| AnnotatedElementUtils.hasAnnotation(method, McpPrompt.class));
		return found[0];
	}
}
