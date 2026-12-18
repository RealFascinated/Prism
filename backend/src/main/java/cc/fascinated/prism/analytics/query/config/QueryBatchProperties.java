package cc.fascinated.prism.analytics.query.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limits of the batch query endpoint, bound from {@code prism.query.batch}.
 *
 * @param maxQueries  most queries one batch may hold
 * @param concurrency most queries of one batch that run at once; keep it well below the query connection pool so a
 *                    batch cannot starve other requests
 */
@ConfigurationProperties("prism.query.batch")
public record QueryBatchProperties(@DefaultValue("50") int maxQueries, @DefaultValue("4") int concurrency) {
}
