package az.tarlan.observability_banking_lab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "app.faults.rate=1")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class FaultInjectionTests {

	private static final List<Integer> EXPECTED = List.of(400, 409, 429, 500, 502, 503, 504);

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcClient jdbc;

	@Test
	void readFailsWithInjectedStatus() throws Exception {
		long id = createAccount("10.00");
		for (String path : List.of("", "/balance", "/transactions")) {
			int status = mockMvc.perform(get("/api/v1/accounts/" + id + path)).andReturn().getResponse().getStatus();
			assertThat(status).isIn(EXPECTED);
		}
	}

	@Test
	void injectedErrorRollsPaymentBack() throws Exception {
		long source = createAccount("10.00");
		long destination = createAccount("0.00");

		int status = mockMvc.perform(post("/api/v1/payments")
				.header("Idempotency-Key", UUID.randomUUID().toString())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"sourceAccountId": %d, "destinationAccountId": %d, "amount": 1.00, "currency": "EUR"}"""
						.formatted(source, destination)))
				.andReturn().getResponse().getStatus();

		assertThat(status).isIn(EXPECTED);
		assertThat(jdbc.sql("SELECT balance::text FROM accounts WHERE id = ?").param(source)
				.query(String.class).single()).isEqualTo("10.00");
		assertThat(jdbc.sql("SELECT count(*) FROM payments WHERE source_account_id = ?").param(source)
				.query(Long.class).single()).isZero();
	}

	private long createAccount(String balance) {
		return jdbc.sql("INSERT INTO accounts (balance) VALUES (CAST(? AS NUMERIC)) RETURNING id")
				.param(balance).query(Long.class).single();
	}

}
