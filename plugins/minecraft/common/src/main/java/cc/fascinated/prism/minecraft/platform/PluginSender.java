package cc.fascinated.prism.minecraft.platform;

import net.kyori.adventure.text.Component;

/**
 * Whoever runs a command or receives an admin notice: the console, a player or an operator. Adapters implement it and
 * deliver {@link #reply(Component)} on the sender's own thread.
 */
public interface PluginSender {

	/** The permission that lets a sender reload the configuration and receive admin notices. */
	String ADMIN_PERMISSION = "prism.admin";

	/**
	 * Tells whether this sender is the server console.
	 *
	 * @return true for the console
	 */
	boolean isConsole();

	/**
	 * Tells whether this sender holds a permission.
	 *
	 * @param permission the permission node
	 * @return true when the sender holds it
	 */
	boolean hasPermission(String permission);

	/**
	 * Sends one line to the sender, on the thread the sender receives messages on.
	 *
	 * @param message the line, without secrets or personal data
	 */
	void reply(Component message);
}
