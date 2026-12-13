package cc.fascinated.prism.tenancy.org.dto;

import cc.fascinated.prism.common.validation.Slug;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateOrgRequest(
	@Pattern(regexp = ".*\\S.*", message = "Name cannot be blank") @Size(max = 100) String name,
	@Pattern(regexp = Slug.PATTERN, message = Slug.MESSAGE) @Size(min = Slug.MIN_LENGTH, max = Slug.MAX_LENGTH) String slug) {
}
