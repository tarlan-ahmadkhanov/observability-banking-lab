package az.tarlan.observability_banking_lab.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import az.tarlan.observability_banking_lab.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PaymentIdempotencyAndConcurrencyTests {

	private static final int THREADS = 20;

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcClient jdbc;

	private record Response(int status, String body) {

		String paymentId() {
			return JsonPath.read(body, "$.paymentId");
		}

	}

	@Test
	void replayReturnsOriginalPaymentEvenWhenItCouldNotBeRepeated() throws Exception {
		long source = createAccount("10.00");
		long destination = createAccount("0.00");
		String key = UUID.randomUUID().toString();

		Response first = pay(key, source, destination, "10.00");
		jdbc.sql("UPDATE accounts SET status = 'BLOCKED' WHERE id = :id").param("id", source).update();
		// Та же сумма в другой записи — тот же запрос
		Response replay = pay(key, source, destination, "10");

		assertThat(first.status()).isEqualTo(201);
		assertThat(replay.status()).isEqualTo(200);
		assertThat(replay.body()).isEqualTo(first.body());
		assertThat(balance(source)).isEqualTo("0.00");
		assertThat(paymentCount(source)).isEqualTo(1);
	}

	@Test
	void sameKeyWithDifferentRequestIsRejected() throws Exception {
		long source = createAccount("10.00");
		long destination = createAccount("0.00");
		String key = UUID.randomUUID().toString();
		pay(key, source, destination, "1.00");

		assertThat(pay(key, source, destination, "2.00").status()).isEqualTo(422);
		assertThat(pay(key, source, createAccount("0.00"), "1.00").status()).isEqualTo(422);

		assertThat(balance(source)).isEqualTo("9.00");
		assertThat(paymentCount(source)).isEqualTo(1);
	}

	@Test
	void keyIsScopedToSourceAccount() throws Exception {
		long destination = createAccount("0.00");
		String key = UUID.randomUUID().toString();

		assertThat(pay(key, createAccount("5.00"), destination, "1.00").status()).isEqualTo(201);
		assertThat(pay(key, createAccount("5.00"), destination, "1.00").status()).isEqualTo(201);
	}

	@Test
	void keyOfFailedPaymentCanBeUsedAgain() throws Exception {
		long source = createAccount("0.00");
		long destination = createAccount("0.00");
		String key = UUID.randomUUID().toString();

		assertThat(pay(key, source, destination, "1.00").status()).isEqualTo(422);
		jdbc.sql("UPDATE accounts SET balance = 1 WHERE id = :id").param("id", source).update();

		assertThat(pay(key, source, destination, "1.00").status()).isEqualTo(201);
	}

	@Test
	void parallelDebitsNeverOverdraw() throws Exception {
		long source = createAccount("30.00");
		long destination = createAccount("0.00");

		List<Response> responses = inParallel(50,
				i -> () -> pay(UUID.randomUUID().toString(), source, destination, "1.00"));

		assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(30);
		assertThat(responses).filteredOn(r -> r.status() == 422).hasSize(20);
		assertThat(balance(source)).isEqualTo("0.00");
		assertThat(balance(destination)).isEqualTo("30.00");
		assertThat(paymentCount(source)).isEqualTo(30);
	}

	@Test
	void opposingTransfersDoNotDeadlock() throws Exception {
		long a = createAccount("1000.00");
		long b = createAccount("1000.00");

		List<Response> responses = inParallel(200, i -> () -> i % 2 == 0
				? pay(UUID.randomUUID().toString(), a, b, "1.00")
				: pay(UUID.randomUUID().toString(), b, a, "1.00"));

		assertThat(responses).allMatch(r -> r.status() == 201);
		assertThat(balance(a)).isEqualTo("1000.00");
		assertThat(balance(b)).isEqualTo("1000.00");
	}

	@Test
	void concurrentRequestsWithOneKeyPayOnce() throws Exception {
		long source = createAccount("100.00");
		long destination = createAccount("0.00");
		String key = UUID.randomUUID().toString();

		List<Response> responses = inParallel(THREADS, i -> () -> pay(key, source, destination, "1.00"));

		assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(1);
		assertThat(responses).filteredOn(r -> r.status() == 200).hasSize(THREADS - 1);
		assertThat(responses).extracting(Response::paymentId).containsOnly(responses.getFirst().paymentId());
		assertThat(balance(source)).isEqualTo("99.00");
		assertThat(paymentCount(source)).isEqualTo(1);
	}

	/** Задачи стартуют одновременно; зависание (например, на блокировках) прерывается по таймауту. */
	private List<Response> inParallel(int count, IntFunction<Callable<Response>> task) throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(THREADS)) {
			List<Future<Response>> futures = IntStream.range(0, count)
					.mapToObj(i -> executor.submit(() -> {
						start.await();
						return task.apply(i).call();
					}))
					.toList();
			start.countDown();
			List<Response> responses = new ArrayList<>();
			for (Future<Response> future : futures) {
				responses.add(future.get(60, TimeUnit.SECONDS));
			}
			return responses;
		}
	}

	private Response pay(String key, long source, long destination, String amount) throws Exception {
		var response = mockMvc.perform(post("/api/v1/payments")
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"sourceAccountId": %d, "destinationAccountId": %d, "amount": %s, "currency": "EUR"}
						""".formatted(source, destination, amount)))
				.andReturn()
				.getResponse();
		return new Response(response.getStatus(), response.getContentAsString());
	}

	private long createAccount(String balance) {
		return jdbc.sql("INSERT INTO accounts (balance) VALUES (CAST(:balance AS NUMERIC)) RETURNING id")
				.param("balance", balance)
				.query(Long.class)
				.single();
	}

	private String balance(long accountId) {
		return jdbc.sql("SELECT balance::text FROM accounts WHERE id = :id")
				.param("id", accountId)
				.query(String.class)
				.single();
	}

	private long paymentCount(long sourceId) {
		return jdbc.sql("SELECT COUNT(*) FROM payments WHERE source_account_id = :id")
				.param("id", sourceId)
				.query(Long.class)
				.single();
	}

}
