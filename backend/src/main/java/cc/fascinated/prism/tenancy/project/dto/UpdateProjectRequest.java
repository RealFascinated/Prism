package cc.fascinated.prism.tenancy.project.dto;

import cc.fascinated.prism.common.validation.Slug;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateProjectRequest(
	@Pattern(regexp = ".*\\S.*", message = "Name cannot be blank") @Size(max = 100) String name,
	@Pattern(regexp = Slug.PATTERN, message = Slug.MESSAGE) @Size(min = 3, max = 48) String slug,
	@Min(1) @Max(1825) Integer retentionDays) {
}
