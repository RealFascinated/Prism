package cc.fascinated.prism.analytics.pack.config;

import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PackConfiguration {

	@Bean
	PackRegistry packRegistry(ObjectMapper objectMapper) {
		return new PackRegistry(objectMapper, PackRegistry.BUILT_IN_TYPES);
	}
}
