package az.tarlan.observability_banking_lab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RequestIdTests {

	private static final String UUID_PATTERN = "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}";

	@Autowired
	MockMvc mockMvc;

	@Test
	void returnsClientRequestId() throws Exception {
		assertThat(requestIdFor("test-42.a_b")).isEqualTo("test-42.a_b");
	}

	@Test
	void generatesRequestIdWhenMissing() throws Exception {
		assertThat(requestIdFor(null)).matches(UUID_PATTERN);
	}

	@Test
	void replacesUnsafeRequestId() throws Exception {
		assertThat(requestIdFor("bad id\nINFO forged")).matches(UUID_PATTERN);
		assertThat(requestIdFor("x".repeat(65))).matches(UUID_PATTERN);
	}

	/** Счёта нет: заголовок должен быть и в ответах с ошибкой. */
	private String requestIdFor(String header) throws Exception {
		var request = get("/api/v1/accounts/999999999");
		if (header != null) {
			request.header("X-Request-ID", header);
		}
		return mockMvc.perform(request).andReturn().getResponse().getHeader("X-Request-ID");
	}

}
