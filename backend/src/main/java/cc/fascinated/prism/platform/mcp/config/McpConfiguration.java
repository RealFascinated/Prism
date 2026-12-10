package cc.fascinated.prism.platform.mcp.config;

import cc.fascinated.prism.identity.token.service.AccessTokenService;
import cc.fascinated.prism.platform.mcp.auth.McpAuthFilter;
import cc.fascinated.prism.platform.mcp.support.McpAuth;
import cc.fascinated.prism.platform.mcp.support.McpScopeEnforcement;
import cc.fascinated.prism.platform.mcp.support.McpToolVisibility;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import java.util.Map;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the stateless MCP transport so every tool call carries the authenticated access token. Stateless is
 * deliberate: Prism needs no sampling or elicitation, and tools get their identity from the transport context
 * instead of thread-locals, which the MCP SDK does not keep across its scheduler hops.
 */
@Configuration
public class McpConfiguration {

	/**
	 * The MCP wire format omits null fields, which only spend a model's context. Null entries of a map are kept: the
	 * framework converts tool arguments through this mapper, and a JSON merge patch sends {@code null} to remove a key.
	 * Declared here rather than inherited from Spring AI's autoconfiguration so the name this configuration injects is
	 * its own.
	 */
	@Bean(defaultCandidate = false)
	JsonMapper mcpServerJsonMapper(@Qualifier("jacksonJsonMapper") JsonMapper applicationJsonMapper) {
		return applicationJsonMapper.rebuild().changeDefaultPropertyInclusion(
			(inclusion) -> JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.ALWAYS))
			.build();
	}

	/**
	 * Builds the stateless transport, carrying the authenticated principal into each tool call.
	 *
	 * @param jsonMapper the MCP wire mapper
	 * @param properties supplies the endpoint path
	 */
	@Bean
	WebMvcStatelessServerTransport webMvcStatelessServerTransport(
		@Qualifier("mcpServerJsonMapper") JsonMapper jsonMapper, McpServerStreamableHttpProperties properties) {
		return WebMvcStatelessServerTransport.builder().jsonMapper(new JacksonMcpJsonMapper(jsonMapper))
			.messageEndpoint(properties.getMcpEndpoint())
			.contextExtractor((request) -> request.attribute(McpAuthFilter.PRINCIPAL_ATTRIBUTE)
				.<McpTransportContext>map(
					(principal) -> McpTransportContext.create(Map.of(McpAuth.PRINCIPAL_KEY, principal)))
				.orElse(McpTransportContext.EMPTY))
			.build();
	}

	/**
	 * Registers the filter that authenticates access tokens on the MCP endpoint only.
	 *
	 * @param accessTokenService resolves a bearer token to its principal
	 * @param properties supplies the endpoint path
	 * @param jsonMapper writes the problem response
	 */
	@Bean
	FilterRegistrationBean<McpAuthFilter> mcpAuthFilter(AccessTokenService accessTokenService,
		McpServerStreamableHttpProperties properties, @Qualifier("mcpServerJsonMapper") JsonMapper jsonMapper) {
		FilterRegistrationBean<McpAuthFilter> registration = new FilterRegistrationBean<>(
			new McpAuthFilter(accessTokenService, jsonMapper));
		registration.addUrlPatterns(properties.getMcpEndpoint(), properties.getMcpEndpoint() + "/*");
		return registration;
	}

	@Bean
	static McpScopeEnforcement mcpScopeEnforcement() {
		return new McpScopeEnforcement();
	}

	@Bean
	McpToolVisibility mcpToolVisibility(ListableBeanFactory beans) {
		return new McpToolVisibility(beans);
	}
}
