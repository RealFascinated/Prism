package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.status.PluginFault;
import java.util.List;

/**
 * The outcome of loading the config file.
 *
 * @param config the usable settings, or null when any fault stops the plugin from delivering
 * @param faults every problem found, empty when the config is usable
 */
public record PluginConfigLoad(PluginConfig config, List<PluginFault> faults) {
}
