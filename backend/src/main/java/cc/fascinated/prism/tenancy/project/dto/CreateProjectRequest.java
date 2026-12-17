package cc.fascinated.prism.tenancy.project.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.common.validation.Slug;
import cc.fascinated.prism.tenancy.project.model.ProjectRetention;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateProjectRequest(
	@NotBlank @Size(max = 100) String name,
	@NotBlank @Pattern(regexp = Slug.PATTERN, message = Slug.MESSAGE) @Size(min = Slug.MIN_LENGTH, max = Slug.MAX_LENGTH) String slug,
	@OptionalProperty @Schema(description = "Days to keep events", defaultValue = "" + ProjectRetention.DEFAULT_DAYS) @Min(ProjectRetention.MIN_DAYS) @Max(ProjectRetention.MAX_DAYS) Integer retentionDays,
	@OptionalProperty @Schema(description = "Project type from the list of project types; omit for generic") String type) {
}
