package cc.fascinated.prism.tenancy.project.dto;

import cc.fascinated.prism.common.validation.Slug;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateProjectRequest(
	@NotBlank @Size(max = 100) String name,
	@NotBlank @Pattern(regexp = Slug.PATTERN, message = Slug.MESSAGE) @Size(min = 3, max = 48) String slug,
	@Schema(description = "Days to keep events", defaultValue = "395") @Min(1) @Max(1825) Integer retentionDays) {
}
