package az.tarlan.observability_banking_lab.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import az.tarlan.observability_banking_lab.TestcontainersConfiguration;
import az.tarlan.observability_banking_lab.transaction.TransactionRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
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
@Import(TestcontainersConfiguration.class)
class PaymentApiTests {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcClient jdbc;

	@MockitoSpyBean
	TransactionRepository transactions;

	/** Пример из раздела 3.2 требований. */
	@Test
	void transferMovesMoneyAndRecordsBothEntries() throws Exception {
		long source = createAccount("1000.00", "ACTIVE");
		long destination = createAccount("500.00", "ACTIVE");

		String body = pay(source, destination, "100.00", "EUR")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("COMPLETED"))
				.andExpect(jsonPath("$.amount").value(100.0))
				.andReturn().getResponse().getContentAsString();
		String paymentId = JsonPath.read(body, "$.paymentId");

		assertThat(balance(source)).isEqualTo("900.00");
		assertThat(balance(destination)).isEqualTo("600.00");
		assertThat(jdbc.sql("SELECT type || ' ' || account_id || ' ' || amount FROM transactions WHERE payment_id = :id ORDER BY type")
				.param("id", UUID.fromString(paymentId))
				.query(String.class)
				.list())
				.containsExactly("CREDIT " + destination + " 100.00", "DEBIT " + source + " 100.00");
		mockMvc.perform(get("/api/v1/payments/{id}", paymentId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.currency").value("EUR"))
				.andExpect(jsonPath("$.sourceAccountId").value(source))
				.andExpect(jsonPath("$.destinationAccountId").value(destination));
	}

	@Test
	void wholeBalanceCanBeTransferred() throws Exception {
		long source = createAccount("10.00", "ACTIVE");
		pay(source, createAccount("0.00", "ACTIVE"), "10.00", "EUR")
				.andExpect(status().isCreated())
				.andExpect(header().exists("Location"));
		assertThat(balance(source)).isEqualTo("0.00");
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({
			"мало средств,            ACTIVE,  ACTIVE,  10.01, EUR, 422",
			"отправитель заблокирован, BLOCKED, ACTIVE,  1.00,  EUR, 422",
			"получатель заблокирован,  ACTIVE,  BLOCKED, 1.00,  EUR, 422",
			"другая валюта,            ACTIVE,  ACTIVE,  1.00,  USD, 422",
			"нулевая сумма,            ACTIVE,  ACTIVE,  0.00,  EUR, 400",
			"отрицательная сумма,      ACTIVE,  ACTIVE,  -1.00, EUR, 400",
			"три знака после точки,    ACTIVE,  ACTIVE,  1.001, EUR, 400" })
	void rejectedTransferChangesNothing(String name, String sourceStatus, String destinationStatus, String amount,
			String currency, int expected) throws Exception {
		long source = createAccount("10.00", sourceStatus);
		long destination = createAccount("10.00", destinationStatus);

		pay(source, destination, amount, currency).andExpect(status().is(expected));

		assertUnchanged(source, destination);
	}

	@Test
	void sameAndUnknownAccountsAreRejected() throws Exception {
		long account = createAccount("10.00", "ACTIVE");

		pay(account, account, "1.00", "EUR").andExpect(status().isBadRequest());
		pay(account, 999999999, "1.00", "EUR").andExpect(status().isNotFound());
		pay(999999999, account, "1.00", "EUR").andExpect(status().isNotFound());

		assertThat(balance(account)).isEqualTo("10.00");
	}

	@Test
	void missingFieldsAndHeaderAreBadRequest() throws Exception {
		mockMvc.perform(post("/api/v1/payments")
				.header("Idempotency-Key", "k")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors.amount").exists())
				.andExpect(jsonPath("$.errors.sourceAccountId").exists());
		mockMvc.perform(post("/api/v1/payments")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"sourceAccountId": 1, "destinationAccountId": 2, "amount": 1, "currency": "EUR"}
						"""))
				.andExpect(status().isBadRequest());
	}

	@Test
	void unknownPaymentIsNotFound() throws Exception {
		mockMvc.perform(get("/api/v1/payments/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
	}

	/** Сбой на последнем шаге: балансы уже изменены, платёж вставлен — всё должно откатиться. */
	@Test
	void failureInTheMiddleRollsEverythingBack() throws Exception {
		long source = createAccount("10.00", "ACTIVE");
		long destination = createAccount("10.00", "ACTIVE");
		doThrow(new IllegalStateException("сбой")).when(transactions)
				.recordPayment(any(), anyLong(), anyLong(), any());

		org.assertj.core.api.Assertions
				.assertThatThrownBy(() -> pay(source, destination, "1.00", "EUR"))
				.hasRootCauseMessage("сбой");

		assertUnchanged(source, destination);
	}

	private ResultActions pay(long source, long destination, String amount, String currency) throws Exception {
		return mockMvc.perform(post("/api/v1/payments")
				.header("Idempotency-Key", UUID.randomUUID().toString())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"sourceAccountId": %d, "destinationAccountId": %d, "amount": %s, "currency": "%s"}
						""".formatted(source, destination, amount, currency)));
	}

	private long createAccount(String balance, String status) {
		return jdbc.sql("INSERT INTO accounts (balance, status) VALUES (CAST(:balance AS NUMERIC), :status) RETURNING id")
				.param("balance", balance)
				.param("status", status)
				.query(Long.class)
				.single();
	}

	private String balance(long accountId) {
		return jdbc.sql("SELECT balance::text FROM accounts WHERE id = :id")
				.param("id", accountId)
				.query(String.class)
				.single();
	}

	private void assertUnchanged(long source, long destination) {
		assertThat(List.of(balance(source), balance(destination))).containsExactly("10.00", "10.00");
		assertThat(jdbc.sql("SELECT COUNT(*) FROM payments WHERE source_account_id = :id")
				.param("id", source)
				.query(Long.class)
				.single()).isZero();
		assertThat(jdbc.sql("SELECT COUNT(*) FROM transactions WHERE account_id IN (:source, :destination)")
				.param("source", source)
				.param("destination", destination)
				.query(Long.class)
				.single()).isZero();
	}

}
