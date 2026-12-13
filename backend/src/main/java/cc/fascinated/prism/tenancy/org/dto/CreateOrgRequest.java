package cc.fascinated.prism.tenancy.org.dto;

import cc.fascinated.prism.common.validation.Slug;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateOrgRequest(
	@NotBlank @Size(max = 100) String name,
	@NotBlank @Pattern(regexp = Slug.PATTERN, message = Slug.MESSAGE) @Size(min = Slug.MIN_LENGTH, max = Slug.MAX_LENGTH) String slug) {
}
