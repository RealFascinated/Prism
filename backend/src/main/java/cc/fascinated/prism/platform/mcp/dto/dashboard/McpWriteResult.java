package cc.fascinated.prism.platform.mcp.dto.dashboard;

import cc.fascinated.prism.common.config.OptionalProperty;
import java.util.List;

/**
 * What a write tool returns. With {@code dryRun} nothing was saved: version and revision are the numbers the save would
 * get, and the outline carries the full definition that would be stored.
 *
 * @param dryRun whether this is a preview of the save
 * @param version the dashboard version after the save; send it as the expected version of the next edit
 * @param revision the number of the revision the save created, or of the current one when nothing changed
 * @param path the dashboard's address in the app, or {@code null} for a dry-run create
 * @param outline the dashboard after the save
 * @param warnings things worth a look that did not stop the save, such as a panel that returned no data
 */
public record McpWriteResult(boolean dryRun, int version, int revision, @OptionalProperty String path, McpDashboardOutline outline,
	List<String> warnings) {
}
