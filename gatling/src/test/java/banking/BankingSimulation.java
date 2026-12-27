package banking;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.doSwitch;
import static io.gatling.javaapi.core.CoreDsl.feed;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.onCase;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Stream;

import io.gatling.javaapi.core.Simulation;

/**
 * Открытая модель нагрузки: каждый виртуальный пользователь делает ровно один запрос,
 * поэтому пользователей в секунду = запросов в секунду.
 * <p>
 * Тип запроса, счета и суммы берутся из генератора с заданным seed, так что
 * последовательность запросов повторяется от прогона к прогону.
 */
public abstract class BankingSimulation extends Simulation {

	/** Соответствуют данным из db/seed.sql. */
	private static final int ACCOUNTS = 10_000;

	private static final int SEEDED_PAYMENTS = 500_000;

	protected BankingSimulation(int defaultWriteShare) {
		String baseUrl = System.getProperty("baseUrl", "http://localhost:8080");
		int rps = Integer.getInteger("rps", 50);
		int rampSeconds = Integer.getInteger("rampSeconds", 30);
		int durationSeconds = Integer.getInteger("durationSeconds", 300);
		int writeShare = Integer.getInteger("writeShare", defaultWriteShare);
		long seed = Long.getLong("seed", 1L);
		// Больше 0 нужно только при включённых искусственных ошибках (FAULT_RATE)
		double maxFailedPercent = Double.parseDouble(System.getProperty("maxFailedPercent", "0"));
		if (writeShare < 0 || writeShare > 100) {
			throw new IllegalArgumentException("writeShare должен быть от 0 до 100: " + writeShare);
		}

		System.out.printf("%s: baseUrl=%s rps=%d rampSeconds=%d durationSeconds=%d writeShare=%d seed=%d%n",
				getClass().getSimpleName(), baseUrl, rps, rampSeconds, durationSeconds, writeShare, seed);

		var protocol = http.baseUrl(baseUrl)
				.acceptHeader("application/json")
				.contentTypeHeader("application/json")
				// Без этого каждый пользователь открывал бы новое TCP-соединение
				.shareConnections();

		var requests = new Random(seed);
		var scenario = scenario(getClass().getSimpleName())
				.exec(feed(Stream.generate(() -> nextRequest(requests, writeShare)).iterator()))
				.exec(doSwitch("#{operation}").on(
						onCase("account").then(http("GET account")
								.get("/api/v1/accounts/#{accountId}")
								.check(status().is(200))),
						onCase("balance").then(http("GET balance")
								.get("/api/v1/accounts/#{accountId}/balance")
								.check(status().is(200))),
						onCase("history").then(http("GET history")
								.get("/api/v1/accounts/#{accountId}/transactions?page=#{page}&size=20")
								.check(status().is(200))),
						onCase("payment").then(http("GET payment")
								.get("/api/v1/payments/#{paymentId}")
								.check(status().is(200))),
						onCase("transfer").then(http("POST payment")
								.post("/api/v1/payments")
								// Всегда новый ключ: иначе повторный прогон получал бы повторы вместо платежей
								.header("Idempotency-Key", session -> UUID.randomUUID().toString())
								.body(StringBody("""
										{"sourceAccountId": #{accountId}, "destinationAccountId": #{destinationId}, \
										"amount": #{amount}, "currency": "EUR"}"""))
								.check(status().is(201)))));

		setUp(scenario.injectOpen(
				rampUsersPerSec(1).to(rps).during(Duration.ofSeconds(rampSeconds)),
				constantUsersPerSec(rps).during(Duration.ofSeconds(durationSeconds))))
				.protocols(protocol)
				// Прогон с большей долей ошибок считается неуспешным
				.assertions(global().failedRequests().percent().lte(maxFailedPercent));
	}

	/** Чтение: 25% счёт, 35% баланс, 30% история, 10% платёж. */
	private static Map<String, Object> nextRequest(Random random, int writeShare) {
		String operation;
		if (random.nextInt(100) < writeShare) {
			operation = "transfer";
		}
		else {
			int read = random.nextInt(100);
			operation = read < 25 ? "account" : read < 60 ? "balance" : read < 90 ? "history" : "payment";
		}
		int accountId = 1 + random.nextInt(ACCOUNTS);
		int destinationId = 1 + (accountId + random.nextInt(ACCOUNTS - 1)) % ACCOUNTS;
		return Map.of(
				"operation", operation,
				"accountId", accountId,
				"destinationId", destinationId,
				"amount", String.format(Locale.ROOT, "%.2f", (100 + random.nextInt(9901)) / 100.0),
				"page", random.nextInt(5),
				"paymentId", seededPaymentId(1 + random.nextInt(SEEDED_PAYMENTS)));
	}

	/** Тот же ID, что md5('payment-' || n)::uuid в db/seed.sql. */
	private static String seededPaymentId(int number) {
		try {
			byte[] md5 = MessageDigest.getInstance("MD5").digest(("payment-" + number).getBytes(StandardCharsets.UTF_8));
			String hex = HexFormat.of().formatHex(md5);
			return hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16) + "-"
					+ hex.substring(16, 20) + "-" + hex.substring(20);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
