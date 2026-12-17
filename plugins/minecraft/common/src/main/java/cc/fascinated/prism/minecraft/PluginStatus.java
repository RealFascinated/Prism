package cc.fascinated.prism.minecraft;

import java.time.Instant;
import java.util.List;

/**
 * What the admin sees about delivery. The current faults are listed while they last; {@code lastFault} stays after
 * recovery so the admin can still see what went wrong before.
 *
 * @param exportsEnabled whether events are being exported now
 * @param faults the faults that stop or limit delivery now, empty when healthy
 * @param lastRegisteredAt when the server last registered successfully, or null when it never has
 * @param lastFault the most recent registration fault, or null when there never was one
 */
public record PluginStatus(boolean exportsEnabled, List<PluginFault> faults, Instant lastRegisteredAt, PluginFault lastFault) {
}
