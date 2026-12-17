package cc.fascinated.prism.analytics.ingest.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.service.IngestService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.web.ClientIpProperties;
import cc.fascinated.prism.common.web.ClientIpResolver;
import cc.fascinated.prism.common.exception.ProblemExceptionHandler;
import cc.fascinated.prism.common.web.ApiPaths;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class IngestContentNegotiationTests {

	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		IngestService ingestService = mock(IngestService.class);
		IngestProperties properties = mock(IngestProperties.class);
		when(ingestService.authenticateHeader(any(), any()))
			.thenThrow(new ApiException(HttpStatus.UNAUTHORIZED, "invalid_key", "The API key is not valid for this request"));
		mockMvc = MockMvcBuilders.standaloneSetup(new IngestController(ingestService, properties,
			new ClientIpResolver(new ClientIpProperties("CF-Connecting-IP", List.of()))))
			.setControllerAdvice(new ProblemExceptionHandler()).build();
	}

	@ParameterizedTest
	@ValueSource(strings = {"application/json, application/problem+json", "application/json", "application/problem+json", "*/*"})
	void failureIsAProblemBodyForEveryAcceptTheClientsSend(String accept) throws Exception {
		mockMvc.perform(post(ApiPaths.INGEST).contentType(MediaType.APPLICATION_JSON).header("Accept", accept)
				.content("{}"))
			.andExpect(status().isUnauthorized())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("invalid_key"));
	}

	@Test
	void failureWithoutAcceptHeaderIsAProblemBody() throws Exception {
		mockMvc.perform(post(ApiPaths.INGEST).contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("invalid_key"));
	}
}
