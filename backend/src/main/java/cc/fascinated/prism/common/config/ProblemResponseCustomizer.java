package cc.fascinated.prism.common.config;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import java.util.Map;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ProblemDetail;

/**
 * Gives every 4xx and 5xx response that does not already declare a problem body (springdoc otherwise copies the success schema into it) the standard {@code application/problem+json} problem schema, so
 * endpoints only declare the status and a short description for each error.
 */
@Configuration(proxyBeanMethods = false)
public class ProblemResponseCustomizer {

	private static final String PROBLEM_MEDIA_TYPE = org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE;

	@Bean
	GlobalOpenApiCustomizer problemResponses() {
		return (openApi) -> {
			Components components = openApi.getComponents();
			ModelConverters.getInstance().readAll(new AnnotatedType(ProblemDetail.class))
				.forEach(components::addSchemas);
			Content problemContent = new Content().addMediaType(PROBLEM_MEDIA_TYPE,
				new MediaType().schema(new Schema<>().$ref("#/components/schemas/ProblemDetail")));
			openApi.getPaths().values().forEach((pathItem) -> pathItem.readOperations().forEach((operation) -> {
				for (Map.Entry<String, ApiResponse> entry : operation.getResponses().entrySet()) {
					if (isError(entry.getKey()) && !hasProblemContent(entry.getValue())) {
						entry.getValue().setContent(problemContent);
					}
				}
			}));
		};
	}

	private static boolean hasProblemContent(ApiResponse response) {
		return response.getContent() != null && response.getContent().containsKey(PROBLEM_MEDIA_TYPE);
	}

	private static boolean isError(String responseCode) {
		return responseCode.startsWith("4") || responseCode.startsWith("5");
	}
}
