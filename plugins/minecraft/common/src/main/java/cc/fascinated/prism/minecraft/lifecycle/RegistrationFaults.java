package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.minecraft.status.PluginFault;

/**
 * Turns a registration the backend refused into the fault an admin reads. The backend's conflict codes get a sentence
 * that says what to do about them; any other refusal shows the backend's own code and detail, so the admin can look
 * the code up.
 */
public final class RegistrationFaults {

	/**
	 * Builds the fault for a refused registration.
	 *
	 * @param problemCode the backend's stable problem code, or null when the reply had none
	 * @param problemDetail the backend's detail text, or null when the reply had none
	 * @param message the client's description of the failure, shown only when the reply had no problem code
	 * @return the fault to show in logs and status
	 */
	public static PluginFault refusal(String problemCode, String problemDetail, String message) {
		if (problemCode == null) {
			return new PluginFault(PluginFault.Kind.REJECTED, null, "Prism refused the server registration: " + message);
		}
		String specific = specificMessage(problemCode);
		if (specific != null) {
			return new PluginFault(PluginFault.Kind.REJECTED, null, specific);
		}
		String detail = problemDetail == null ? "" : ": " + problemDetail;
		return new PluginFault(PluginFault.Kind.REJECTED, null, "Prism refused the server registration (" + problemCode + ")" + detail);
	}

	/**
	 * Returns the sentence for a conflict code the admin can act on, or null for a code without one.
	 *
	 * @param problemCode the backend's problem code
	 * @return the sentence, or null when the code has none
	 */
	private static String specificMessage(String problemCode) {
		return switch (problemCode) {
			case "server_archived" -> "This server is archived in Prism. Restore it there before it registers again.";
			case "server_layer_conflict" -> "This server ID belongs to a server of the other kind. Delete its server.id line in config.yml to get a new ID.";
			case "server_id_conflict" -> "Another running server uses this server ID. Delete the server.id line in config.yml on the copy, then restart it.";
			case "proxy_link_taken" -> "Another backend already uses this proxy name. Give this backend a name the proxy does not use yet.";
			case "version_conflict" -> "Prism changed this server while it registered. Check that no other installation uses this server ID.";
			default -> null;
		};
	}
}
