package cc.fascinated.prism.common.web;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Request limits shared by the whole API, bound from {@code prism.web}.
 *
 * @param maxJsonBodySize largest JSON request body, measured on the raw bytes before any parsing; the ingest endpoint
 * has its own limit
 */
@ConfigurationProperties("prism.web")
public record WebProperties(@DefaultValue("256KB") DataSize maxJsonBodySize) {
}
