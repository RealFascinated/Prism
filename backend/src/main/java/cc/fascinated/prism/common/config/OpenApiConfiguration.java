package cc.fascinated.prism.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

	@Bean
	OpenAPI prismOpenApi() {
		return new OpenAPI()
			// A relative server keeps the spec independent of the host and random port it was generated on.
			.servers(java.util.List.of(new Server().url("/")))
			.info(new Info().title("Prism API").version("v1"))
			.components(new Components().addSecuritySchemes("apiKey",
				new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer")
					.description("Per-project ingest API key")));
	}
}
