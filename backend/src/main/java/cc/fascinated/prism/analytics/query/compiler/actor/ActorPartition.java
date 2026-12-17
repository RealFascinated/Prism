package cc.fascinated.prism.analytics.query.compiler.actor;

import java.util.List;

/**
 * The partition an actor query selects. Its events carry the value in the partition key, and a proxy may route them
 * to it by one of the alternate names instead.
 *
 * @param value          the partition value whose sessions and events are read
 * @param alternateNames the names other than the value that the partition's proxied events carry in {@code to_server},
 *                       empty when the selection is a plain partition filter
 */
public record ActorPartition(String value, List<String> alternateNames) {
}
