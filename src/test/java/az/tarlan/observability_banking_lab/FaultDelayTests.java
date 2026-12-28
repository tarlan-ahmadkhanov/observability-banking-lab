package az.tarlan.observability_banking_lab;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = { "app.faults.db-read-delay-ms=150", "app.faults.db-transfer-delay-ms=250",
		"app.faults.app-delay-ms=100", "app.faults.app-cpu-ms=30", "app.faults.app-memory-mb=16" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class FaultDelayTests {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcClient jdbc;

	@Test
	void readIsDelayedByApplicationAndDatabase() throws Exception {
		long id = createAccount("10.00");

		long start = System.nanoTime();
		mockMvc.perform(get("/api/v1/accounts/" + id)).andExpect(status().isOk());

		assertThat(millisSince(start)).isGreaterThanOrEqualTo(280);
	}

	@Test
	void delayedTransferStaysCorrect() throws Exception {
		long source = createAccount("10.00");
		long destination = createAccount("0.00");

		long start = System.nanoTime();
		mockMvc.perform(post("/api/v1/payments")
				.header("Idempotency-Key", UUID.randomUUID().toString())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"sourceAccountId": %d, "destinationAccountId": %d, "amount": 1.00, "currency": "EUR"}"""
						.formatted(source, destination)))
				.andExpect(status().isCreated());

		assertThat(millisSince(start)).isGreaterThanOrEqualTo(380);
		assertThat(balance(source)).isEqualTo("9.00");
		assertThat(balance(destination)).isEqualTo("1.00");
	}

	private static long millisSince(long start) {
		return (System.nanoTime() - start) / 1_000_000;
	}

	private String balance(long id) {
		return jdbc.sql("SELECT balance::text FROM accounts WHERE id = ?").param(id).query(String.class).single();
	}

	private long createAccount(String balance) {
		return jdbc.sql("INSERT INTO accounts (balance) VALUES (CAST(? AS NUMERIC)) RETURNING id")
				.param(balance).query(Long.class).single();
	}

}
