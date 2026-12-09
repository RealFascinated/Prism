package cc.fascinated.prism.common.exception;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

class ProblemExceptionHandlerTests {

	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		mockMvc = MockMvcBuilders.standaloneSetup(new FailingController())
			.setControllerAdvice(new ProblemExceptionHandler()).build();
	}

	@Test
	void rendersApiExceptionWithItsStatusAndCode() throws Exception {
		mockMvc.perform(post("/api-exception"))
			.andExpect(status().isConflict())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("duplicate"))
			.andExpect(jsonPath("$.detail").value("Already there"));
	}

	@Test
	void rendersBeanValidationFailureAsValidationFailed() throws Exception {
		mockMvc.perform(post("/validated").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
			.andExpect(status().isBadRequest())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("validation_failed"));
	}

	@Test
	void rendersMalformedBodyAsUnreadableBody() throws Exception {
		mockMvc.perform(post("/validated").contentType(MediaType.APPLICATION_JSON).content("{not json"))
			.andExpect(status().isBadRequest())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("unreadable_body"))
			.andExpect(jsonPath("$.detail").value("The request body is missing or unreadable"));
	}

	@Test
	void rendersUnexpectedFailureAsInternalErrorWithoutLeakingDetails() throws Exception {
		mockMvc.perform(post("/boom"))
			.andExpect(status().is(HttpStatus.INTERNAL_SERVER_ERROR.value()))
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("internal_error"))
			.andExpect(jsonPath("$.detail").value("An unexpected error occurred"))
			.andExpect(content().string(not(containsString("secret database password"))))
			.andExpect(content().string(not(containsString("IllegalStateException"))));
	}

	@RestController
	static class FailingController {

		record Payload(@NotBlank String name) {
		}

		@PostMapping("/api-exception")
		void apiException() {
			throw new ApiException(HttpStatus.CONFLICT, "duplicate", "Already there");
		}

		@PostMapping("/validated")
		void validated(@Valid @RequestBody Payload payload) {
		}

		@PostMapping("/boom")
		void boom() {
			throw new IllegalStateException("secret database password");
		}
	}
}
