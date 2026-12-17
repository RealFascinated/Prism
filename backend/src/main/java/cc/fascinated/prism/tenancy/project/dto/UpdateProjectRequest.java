package cc.fascinated.prism.tenancy.project.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.common.validation.Slug;
import cc.fascinated.prism.tenancy.project.model.ProjectRetention;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateProjectRequest(
	@OptionalProperty @Pattern(regexp = ".*\\S.*", message = "Name cannot be blank") @Size(max = 100) String name,
	@OptionalProperty @Pattern(regexp = Slug.PATTERN, message = Slug.MESSAGE) @Size(min = Slug.MIN_LENGTH, max = Slug.MAX_LENGTH) String slug,
	@OptionalProperty @Min(ProjectRetention.MIN_DAYS) @Max(ProjectRetention.MAX_DAYS) Integer retentionDays) {
}
