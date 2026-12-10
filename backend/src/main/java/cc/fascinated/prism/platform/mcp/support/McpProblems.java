package cc.fascinated.prism.platform.mcp.support;

import cc.fascinated.prism.analytics.dashboard.validation.DashboardProblem;
import cc.fascinated.prism.platform.mcp.dto.McpProblem;
import cc.fascinated.prism.platform.mcp.guide.GuideTopic;
import java.util.List;

/**
 * Turns validator problems into tool output.
 */
public final class McpProblems {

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
