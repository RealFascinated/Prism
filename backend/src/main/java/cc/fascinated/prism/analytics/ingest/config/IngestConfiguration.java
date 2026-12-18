package cc.fascinated.prism.analytics.ingest.config;

import cc.fascinated.prism.analytics.ingest.commit.IngestCommitProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({IngestProperties.class, IngestCommitProperties.class})
public class IngestConfiguration {
}
