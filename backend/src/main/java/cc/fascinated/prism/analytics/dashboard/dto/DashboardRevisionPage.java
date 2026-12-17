package cc.fascinated.prism.analytics.dashboard.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record DashboardRevisionPage(@Schema(description = "Newest first") List<DashboardRevisionSummaryResponse> revisions,
	@OptionalProperty @Schema(description = "Pass as cursor to get the next page; null on the last page") String nextCursor) {
}
