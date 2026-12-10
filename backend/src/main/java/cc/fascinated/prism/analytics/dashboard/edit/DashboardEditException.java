package cc.fascinated.prism.analytics.dashboard.edit;

/**
 * An operation of an edit batch that cannot be applied.
 */
public class DashboardEditException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final int index;

	/**
	 * @param index the position of the operation in the batch, from 0
	 * @param problem what is wrong with it
	 */
	public DashboardEditException(int index, String problem) {
		super(problem);
		this.index = index;
	}

	public int index() {
		return index;
	}
}
