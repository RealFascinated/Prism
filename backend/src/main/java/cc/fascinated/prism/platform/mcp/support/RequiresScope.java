package cc.fascinated.prism.platform.mcp.support;

import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The scope a tool needs. {@link McpScopeEnforcement} refuses calls from tokens without it and
 * {@link McpToolVisibility} leaves the tool out of {@code tools/list} for them.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface RequiresScope {

	AccessTokenScope value();
}
