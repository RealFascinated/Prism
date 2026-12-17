package cc.fascinated.prism.analytics.game.minecraft.server.service;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Republishes the player actor kind when a proxy link changes, because its sessions read the links.
 */
@Component
public class MinecraftProxyLinkRepublisher {

	/** The kind whose sessions read the proxy links. */
	private static final String PLAYER_KIND = "player";

	private final ActorKindService actorKindService;

	public MinecraftProxyLinkRepublisher(ActorKindService actorKindService) {
		this.actorKindService = actorKindService;
	}

	/**
	 * Republishes the player kind of the project whose proxy links changed.
	 *
	 * @param event the proxy link change
	 */
	@EventListener
	public void onProxyLinksChanged(ProxyLinksChanged event) {
		actorKindService.republish(event.projectId(), PLAYER_KIND);
	}
}
