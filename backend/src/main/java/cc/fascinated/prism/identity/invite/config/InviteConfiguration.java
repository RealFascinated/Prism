package cc.fascinated.prism.identity.invite.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InviteProperties.class)
public class InviteConfiguration {
}
