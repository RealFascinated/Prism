package cc.fascinated.prism.minecraft.paper.collector;

/**
 * One tick reading. A component is null when the server does not provide it on this platform.
 *
 * @param tps the one-minute TPS, Paper only
 * @param msptMillis the average tick time in milliseconds, Paper only
 * @param regionTpsMinimum the lowest one-minute region TPS among the sampled locations, Folia only
 */
public record TickSnapshot(Double tps, Double msptMillis, Double regionTpsMinimum) {
}
