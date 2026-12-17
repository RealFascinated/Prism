package cc.fascinated.prism.minecraft.paper.listener;

import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.lifecycle.BackendLifecycle;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInputEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Feeds the backend lifecycle with what a player does, so idle time stops counting as active time. Movement counts
 * unless it is a teleport or only a head turn. Controls and interactions count only when {@code sessions.count-input}
 * is on. Cancelled events are ignored, because the player's action did not happen.
 */
public final class ActivityListener implements Listener {

	private final PluginRuntime<PaperConfig> runtime;

	/**
	 * Creates the listener.
	 *
	 * @param runtime supplies the backend lifecycle and the sessions settings
	 */
	public ActivityListener(PluginRuntime<PaperConfig> runtime) {
		this.runtime = runtime;
	}

	/**
	 * Counts a position change as activity.
	 *
	 * @param event the move, which is also fired for teleports and head turns
	 */
	@EventHandler(ignoreCancelled = true)
	public void onPlayerMove(PlayerMoveEvent event) {
		if (event instanceof PlayerTeleportEvent) {
			return;
		}
		Location from = event.getFrom();
		Location to = event.getTo();
		if (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ()) {
			return;
		}
		markActive(event.getPlayer());
	}

	/**
	 * Counts a control input as activity when the server counts input.
	 *
	 * @param event the control input
	 */
	@EventHandler(ignoreCancelled = true)
	public void onPlayerInput(PlayerInputEvent event) {
		markActiveWhenCountingInput(event.getPlayer());
	}

	/**
	 * Counts a block or item interaction as activity when the server counts input.
	 *
	 * @param event the interaction
	 */
	@EventHandler(ignoreCancelled = true)
	public void onPlayerInteract(PlayerInteractEvent event) {
		markActiveWhenCountingInput(event.getPlayer());
	}

	/**
	 * Counts an entity interaction as activity when the server counts input.
	 *
	 * @param event the interaction
	 */
	@EventHandler(ignoreCancelled = true)
	public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
		markActiveWhenCountingInput(event.getPlayer());
	}

	private void markActiveWhenCountingInput(Player player) {
		PaperConfig config = runtime.config();
		if (config != null && config.sessions.countInput) {
			markActive(player);
		}
	}

	private void markActive(Player player) {
		BackendLifecycle lifecycle = runtime.backendLifecycle();
		if (lifecycle != null) {
			lifecycle.markActive(player.getUniqueId());
		}
	}
}
