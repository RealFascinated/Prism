package cc.fascinated.prism.analytics.pack.config;

import cc.fascinated.prism.analytics.actor.service.session.topology.SessionTopologies;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistries;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PackConfiguration {

	@Bean
	PackRegistry packRegistry(ObjectMapper objectMapper, SessionTopologies sessionTopologies,
		ManagedKeyRegistries managedKeyRegistries) {
		return new PackRegistry(objectMapper, PackRegistry.builtInTypes(), sessionTopologies.ids(),
			managedKeyRegistries.ids());
	}
}
