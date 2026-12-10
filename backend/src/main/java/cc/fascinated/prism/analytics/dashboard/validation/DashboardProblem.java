package cc.fascinated.prism.analytics.dashboard.validation;

/**
 * One thing wrong with a dashboard definition.
 *
 * @param path where it is, like {@code panels[1].grid.w}; {@code definition} for the document itself
 * @param reason what is wrong, short and in plain words
 */
public record DashboardProblem(String path, String reason) {

	private static final String SEPARATOR = ": ";

	/**
	 * Splits a validation message of the form {@code path: reason}.
	 *
	 * @param message the message of an {@code invalid_dashboard} failure
	 * @return the problem; a message without a path is about the whole document
	 */
	static DashboardProblem of(String message) {
		int separator = message.indexOf(SEPARATOR);
		if (separator < 0) {
			return new DashboardProblem("definition", message);
		}
		return new DashboardProblem(message.substring(0, separator), message.substring(separator + SEPARATOR.length()));
	}
}
