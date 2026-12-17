package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.minecraft.status.PluginFault;

/**
 * The outcome of linking a secret key. The key is written to the config before Prism is asked, so a refused key stays
 * saved and the admin only has to fix what the problem names.
 *
 * @param saved whether the key was written to the config file
 * @param problem what stopped the link, or null when Prism accepted the server
 */
public record LinkResult(boolean saved, PluginFault problem) {
}
