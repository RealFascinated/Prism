package cc.fascinated.prism.analytics.query.compiler.actor;

import java.util.Map;

/**
 * An actor profile lookup ready to run.
 *
 * @param sql        parameterised ClickHouse SQL with one result row; its columns are the constants of
 *                   {@link ActorProfileCompiler}
 * @param parameters query parameters by name
 */
public record CompiledActorProfile(String sql, Map<String, Object> parameters) {
}
