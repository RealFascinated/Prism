package cc.fascinated.prism.tenancy.project.model;

/**
 * Bounds and default for how many days a project keeps its events, shared by the request validation and the service
 * so the limits are stated once.
 */
public final class ProjectRetention {

	public static final int DEFAULT_DAYS = 395;
	public static final int MIN_DAYS = 1;
	public static final int MAX_DAYS = 1825;
}
