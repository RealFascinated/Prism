package cc.fascinated.prism.platform.mcp.support;

import cc.fascinated.prism.analytics.dashboard.validation.DashboardProblem;
import cc.fascinated.prism.platform.mcp.dto.McpProblem;
import cc.fascinated.prism.platform.mcp.dto.McpProblemDetail;
import cc.fascinated.prism.platform.mcp.guide.GuideTopic;
import java.util.List;

/**
 * Turns validator problems into tool output.
 */
public final class McpProblems {

	/**
	 * Describes validator problems for a failed write: each with the guide topic to open as its hint.
	 *
	 * @param problems the problems from the validator
	 * @return the problems as a write failure reports them
	 */
	public static List<McpProblemDetail> detail(List<DashboardProblem> problems) {
		return problems.stream().map((problem) -> new McpProblemDetail(problem.path(), problem.reason(),
			hint(GuideTopic.forPath(problem.path())))).toList();
	}

	/**
	 * The hint that sends a model to a guide topic.
	 *
	 * @param topic the topic that explains the fix
	 * @return the hint text
	 */
	public static String hint(GuideTopic topic) {
		return "Read get_dashboard_guide topic " + topic.id();
	}

	/**
	 * Adds to each problem the guide topic that explains how to fix it.
	 *
	 * @param problems the problems from the validator
	 * @return the problems as tools report them
	 */
	public static List<McpProblem> describe(List<DashboardProblem> problems) {
		return problems.stream()
			.map((problem) -> new McpProblem(problem.path(), problem.reason(), GuideTopic.forPath(problem.path()).id()))
			.toList();
	}
}
