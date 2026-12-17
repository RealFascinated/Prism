package cc.fascinated.prism.analytics.actor.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ActorBuildProperties.class)
public class ActorBuildConfiguration {
}
