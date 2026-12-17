package cc.fascinated.prism.client.delivery;

/** What the client currently knows about its connection to the server. */
public enum ConnectionState {
	/** No client has been created for this configuration yet. */
	NOT_CONFIGURED,
	/** A client exists but the server has not answered yet. */
	CONNECTING,
	/** The server answers and accepts the key. */
	OK,
	/** The key was refused. */
	UNAUTHORIZED,
	/** The project is archived, so it accepts nothing. */
	PROJECT_ARCHIVED,
	/** The server could not be reached: DNS, TLS or a timeout. */
	UNREACHABLE,
	/** The endpoint answered as if the address does not exist. */
	INVALID_URL,
	/** The server is busy or failing; the client keeps retrying. */
	TEMPORARILY_UNAVAILABLE,
	/**
	 * The server was deleted in Prism, so its ID is refused for good. Terminal: nothing is retried, registered or sent
	 * again with this ID, and queued points are dropped.
	 */
	SERVER_DELETED
}
