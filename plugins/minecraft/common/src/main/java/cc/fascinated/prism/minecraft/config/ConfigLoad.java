package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.status.PluginFault;
import java.util.List;

/**
 * The outcome of a config load. The root is null when a value is invalid or the file cannot be read, because nothing
 * may run on a half-valid config. A failed save keeps the root, since the values were valid and only the file write
 * failed.
 *
 * @param root the hydrated config, or null when a value is invalid
 * @param faults every problem found, empty when the config is clean
 * @param <T> the root type
 */
public record ConfigLoad<T>(T root, List<PluginFault> faults) {
}
