package cc.fascinated.prism.platform.mcp.support;

import cc.fascinated.prism.identity.token.service.AccessTokenService;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Arrays;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ReflectionUtils;

/**
 * Enforces {@link RequiresScope} on every bean with an {@link McpTool} method by wrapping it in a proxy that checks
 * the caller's token before the method runs, so a tool cannot forget the check and the annotation is the only source
 * of truth.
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
			RequiresScope scope = AnnotatedElementUtils.findMergedAnnotation(invocation.getMethod(),
				RequiresScope.class);
			if (scope != null) {
				McpTransportContext context = Arrays.stream(invocation.getArguments())
					.filter(McpTransportContext.class::isInstance).map(McpTransportContext.class::cast).findFirst()
					.orElse(null);
				AccessTokenService.requireScope(McpAuth.require(context), scope.value());
			}
			return invocation.proceed();
		});
		return proxyFactory.getProxy();
	}

	private static boolean hasToolMethod(Class<?> type) {
		boolean[] found = {false};
		ReflectionUtils.doWithMethods(type, (method) -> found[0] = true,
			(method) -> AnnotatedElementUtils.hasAnnotation(method, McpTool.class));
		return found[0];
	}
}
