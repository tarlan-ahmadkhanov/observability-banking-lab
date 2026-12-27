package az.tarlan.observability_banking_lab.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import az.tarlan.observability_banking_lab.TestcontainersConfiguration;
import az.tarlan.observability_banking_lab.transaction.TransactionRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureMetrics
@Import(TestcontainersConfiguration.class)
class PaymentMetricsTests {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	MeterRegistry registry;

	@MockitoSpyBean
	TransactionRepository transactions;

	@Test
	void countsPaymentsByResult() throws Exception {
		long source = createAccount("10.00");
		long destination = createAccount("0.00");
		String key = UUID.randomUUID().toString();
		double completed = count("completed");
		double replayed = count("replayed");
		double insufficient = count("insufficient_funds");
		double notFound = count("account_not_found");

		pay(key, source, destination, "1.00").andExpect(status().isCreated());
		pay(key, source, destination, "1.00").andExpect(status().isOk());
		pay(UUID.randomUUID().toString(), source, destination, "100.00").andExpect(status().isUnprocessableContent());
		pay(UUID.randomUUID().toString(), source, 999999999, "1.00").andExpect(status().isNotFound());

		assertThat(count("completed")).isEqualTo(completed + 1);
		assertThat(count("replayed")).isEqualTo(replayed + 1);
		assertThat(count("insufficient_funds")).isEqualTo(insufficient + 1);
		assertThat(count("account_not_found")).isEqualTo(notFound + 1);
	}

	@Test
	void rolledBackPaymentIsCountedAsError() throws Exception {
		long source = createAccount("10.00");
		long destination = createAccount("0.00");
		double completed = count("completed");
		double errors = count("error");
		doThrow(new IllegalStateException("сбой")).when(transactions)
				.recordPayment(any(), anyLong(), anyLong(), any());

		assertThatThrownBy(() -> pay(UUID.randomUUID().toString(), source, destination, "1.00"))
				.hasRootCauseMessage("сбой");

		assertThat(count("completed")).isEqualTo(completed);
		assertThat(count("error")).isEqualTo(errors + 1);
	}

	@Test
	void prometheusEndpointExposesMetrics() throws Exception {
		mockMvc.perform(get("/api/v1/accounts/{id}", createAccount("1.00"))).andExpect(status().isOk());

		String metrics = mockMvc.perform(get("/actuator/prometheus"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();

		assertThat(metrics)
				.contains("payments_total{result=\"completed\"}")
				.contains("http_server_requests_seconds_bucket")
				// Шаблон пути, а не конкретный ID
				.contains("uri=\"/api/v1/accounts/{id}\"")
				.contains("jvm_memory_used_bytes")
				.contains("hikaricp_connections_active");
	}

	private double count(String result) {
		return registry.get("payments").tag("result", result).counter().count();
	}

	private ResultActions pay(String key, long source, long destination, String amount) throws Exception {
		return mockMvc.perform(post("/api/v1/payments")
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"sourceAccountId": %d, "destinationAccountId": %d, "amount": %s, "currency": "EUR"}
						""".formatted(source, destination, amount)));
	}

	private long createAccount(String balance) {
		return jdbc.sql("INSERT INTO accounts (balance) VALUES (CAST(:balance AS NUMERIC)) RETURNING id")
				.param("balance", balance)
				.query(Long.class)
				.single();
	}

}
