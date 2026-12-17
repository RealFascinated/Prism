package cc.fascinated.prism.minecraft.paper.listener;

import cc.fascinated.prism.minecraft.paper.collector.WorldTally;
import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;

/**
 * Feeds the {@link WorldTally} from Bukkit's load, unload and entity events. The plugin loads at STARTUP, so every
 * chunk and entity of the server passes through these events.
 */
public final class WorldListener implements Listener {

	private final WorldTally tally;

	/**
	 * Creates the listener.
	 *
	 * @param tally the counts the events update
	 */
	public WorldListener(WorldTally tally) {
		this.tally = tally;
	}

	@EventHandler
	public void onWorldLoad(WorldLoadEvent event) {
		tally.worldLoaded(event.getWorld().getName(), event.getWorld().getWorldFolder().toPath());
	}

	@EventHandler
	public void onWorldUnload(WorldUnloadEvent event) {
		tally.worldUnloaded(event.getWorld().getName());
	}

	@EventHandler
	public void onChunkLoad(ChunkLoadEvent event) {
		tally.chunkLoaded(worldName(event.getChunk()));
	}

	@EventHandler
	public void onChunkUnload(ChunkUnloadEvent event) {
		tally.chunkUnloaded(worldName(event.getChunk()));
	}

	@EventHandler
	public void onEntityAdd(EntityAddToWorldEvent event) {
		Entity entity = event.getEntity();
		tally.entityAdded(worldName(entity.getWorld()), mobType(entity));
	}

	@EventHandler
	public void onEntityRemove(EntityRemoveFromWorldEvent event) {
		Entity entity = event.getEntity();
		tally.entityRemoved(worldName(entity.getWorld()), mobType(entity));
	}

	/**
	 * Registers the worlds that already exist, for servers whose worlds load before this listener.
	 */
	public void registerLoadedWorlds() {
		for (World world : Bukkit.getWorlds()) {
			tally.worldLoaded(world.getName(), world.getWorldFolder().toPath());
		}
	}

	private static String worldName(Chunk chunk) {
		return worldName(chunk.getWorld());
	}

	private static String worldName(World world) {
		return world.getName();
	}

	/**
	 * Names a mob by its type key, so the mob reading can group it. Other entities are not mobs.
	 *
	 * @param entity the entity
	 * @return the type key, or null when the entity is not a mob
	 */
	private static String mobType(Entity entity) {
		return entity instanceof Mob ? entity.getType().getKey().getKey() : null;
	}
}
