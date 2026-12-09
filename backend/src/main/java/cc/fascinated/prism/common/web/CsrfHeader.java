package cc.fascinated.prism.common.web;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Documents the CSRF header and its 403 response on a state-changing session endpoint, so the contract is declared
 * once instead of on every operation.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Parameter(in = ParameterIn.HEADER, name = "X-XSRF-TOKEN", required = false,
	description = "Copy of the XSRF-TOKEN cookie",
	schema = @Schema(type = "string"))
@ApiResponse(responseCode = "403")
public @interface CsrfHeader {
}
