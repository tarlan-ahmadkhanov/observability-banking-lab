package az.tarlan.observability_banking_lab;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AccountReadApiTests {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcClient jdbc;

	@Test
	void returnsAccountAndBalance() throws Exception {
		long id = createAccount("900.00");

		mockMvc.perform(get("/api/v1/accounts/{id}", id))
				.andExpect(status().isOk())
				.andExpect(content().json("""
						{"id": %d, "currency": "EUR", "balance": 900.00, "status": "ACTIVE"}
						""".formatted(id), JsonCompareMode.STRICT));
		mockMvc.perform(get("/api/v1/accounts/{id}/balance", id))
				.andExpect(status().isOk())
				.andExpect(content().json("""
						{"accountId": %d, "balance": 900.00, "currency": "EUR"}
						""".formatted(id), JsonCompareMode.STRICT));
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "/balance", "/transactions" })
	void unknownAccountIsNotFound(String suffix) throws Exception {
		mockMvc.perform(get("/api/v1/accounts/999999999" + suffix))
				.andExpect(status().isNotFound())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.detail").value("Счёт 999999999 не найден"));
	}

	@Test
	void historyIsPagedNewestFirstAndLimitedToAccount() throws Exception {
		long account = createAccount("100.00");
		long other = createAccount("100.00");
		UUID oldest = createMovement(account, other, "2026-01-01T10:00:00Z");
		UUID middle = createMovement(account, other, "2026-01-02T10:00:00Z");
		UUID newest = createMovement(account, other, "2026-01-03T10:00:00Z");

		mockMvc.perform(get("/api/v1/accounts/{id}/transactions?size=2", account))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[0].paymentId").value(newest.toString()))
				.andExpect(jsonPath("$.items[1].paymentId").value(middle.toString()))
				.andExpect(jsonPath("$.hasNext").value(true));
		mockMvc.perform(get("/api/v1/accounts/{id}/transactions?size=2&page=1", account))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].paymentId").value(oldest.toString()))
				.andExpect(jsonPath("$.items[0].type").value("DEBIT"))
				.andExpect(jsonPath("$.hasNext").value(false));
	}

	@ParameterizedTest
	@ValueSource(strings = { "size=0", "size=101", "page=-1", "page=abc" })
	void invalidPagingIsBadRequest(String query) throws Exception {
		mockMvc.perform(get("/api/v1/accounts/{id}/transactions?" + query, createAccount("1.00")))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
	}

	private long createAccount(String balance) {
		return jdbc.sql("INSERT INTO accounts (balance) VALUES (CAST(:balance AS NUMERIC)) RETURNING id")
				.param("balance", balance)
				.query(Long.class)
				.single();
	}

	/** Платёж на 1 EUR с парой записей; балансы для чтения истории не важны. */
	private UUID createMovement(long source, long destination, String createdAt) {
		UUID paymentId = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO payments (id, source_account_id, destination_account_id, amount, currency,
				                      status, idempotency_key, request_hash, created_at)
				VALUES (:id, :source, :destination, 1, 'EUR', 'COMPLETED', :key, :hash, CAST(:createdAt AS TIMESTAMPTZ))
				""")
				.param("id", paymentId)
				.param("source", source)
				.param("destination", destination)
				.param("key", paymentId.toString())
				.param("hash", "0".repeat(64))
				.param("createdAt", createdAt)
				.update();
		jdbc.sql("""
				INSERT INTO transactions (payment_id, account_id, type, amount, created_at)
				VALUES (:payment, :source, 'DEBIT', 1, CAST(:createdAt AS TIMESTAMPTZ)),
				       (:payment, :destination, 'CREDIT', 1, CAST(:createdAt AS TIMESTAMPTZ))
				""")
				.param("payment", paymentId)
				.param("source", source)
				.param("destination", destination)
				.param("createdAt", createdAt)
				.update();
		return paymentId;
	}

}
