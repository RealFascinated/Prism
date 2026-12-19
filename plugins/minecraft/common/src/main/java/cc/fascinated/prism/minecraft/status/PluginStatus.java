package cc.fascinated.prism.minecraft.status;

import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.client.delivery.DeliveryStats;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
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
 * @param serverName the name shown in Prism, or null when the configuration does not give a usable one
 * @param software the server software name
 * @param pluginVersion the version of this plugin
 * @param readyUpdateVersion the downloaded version that applies on the next restart, or null when none is waiting
 * @param health the connection state, or null when no connection is open
 * @param delivery the delivery figures of the open connection, or null when no connection is open
 * @param abandonedItems queued items of earlier connections that were not sent when their connection closed
 * @param activity the live figures the adapter reports
 */
public record PluginStatus(
	boolean exportsEnabled,
	List<PluginFault> faults,
	Instant lastRegisteredAt,
	PluginFault lastFault,
	String serverName,
	String software,
	String pluginVersion,
	String readyUpdateVersion,
	ConnectionHealth health,
	DeliveryStats delivery,
	long abandonedItems,
	PluginActivity activity
) {
}
