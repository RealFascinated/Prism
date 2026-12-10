package cc.fascinated.prism.platform.mcp.support;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.platform.mcp.dto.McpProblemDetail;
import java.util.List;

/**
 * A failed tool call. The message is a JSON object with the stable {@code code} and a {@code message}, plus the
 * problem list or the current version when the failure has one, so a model can act on the code instead of parsing
 * prose. The framework turns the exception into an error result whose text is the message followed by the root
 * cause's message; the empty cause keeps that second part blank so the text stays one JSON document.
 */
public class McpToolError extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/**
	 * The body of the error result.
	 *
	 * @param code the stable code, like {@code version_conflict}
	 * @param message what went wrong
	 * @param currentVersion the dashboard's current version, for a version conflict
	 * @param problems every problem found, for an invalid dashboard or operation
	 */
	public record Body(String code, String message, Integer currentVersion, List<McpProblemDetail> problems) {
	}

	private McpToolError(Body body) {
		super(McpJson.write(body), new RuntimeException(""));
	}

	/**
	 * Reports an {@link ApiException} with its code.
	 *
	 * @param exception the failure
	 * @return the tool error
	 */
	public static McpToolError of(ApiException exception) {
		return new McpToolError(new Body(exception.getCode(), exception.getMessage(), null, null));
	}

	/**
	 * Reports a dashboard or operation that cannot be saved, with every problem.
	 *
	 * @param problems the problems, at least one
	 * @return the tool error with code {@code invalid_dashboard}
	 */
	public static McpToolError invalid(List<McpProblemDetail> problems) {
		return new McpToolError(new Body("invalid_dashboard", "Nothing was saved: " + problems.size()
			+ (problems.size() == 1 ? " problem" : " problems") + " to fix, then send the whole call again", null,
			problems));
	}

	/**
	 * Reports an edit that was based on an old version.
	 *
	 * @param expectedVersion the version the caller based the edit on
	 * @param currentVersion the version the dashboard has now
	 * @return the tool error with code {@code version_conflict}
	 */
	public static McpToolError versionConflict(int expectedVersion, int currentVersion) {
		return new McpToolError(new Body("version_conflict",
			"The dashboard is at version " + currentVersion + ", not " + expectedVersion + ". Read it again with "
				+ "get_dashboard and redo the change",
			currentVersion, null));
	}
}
