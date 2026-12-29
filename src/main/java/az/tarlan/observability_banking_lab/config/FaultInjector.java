package az.tarlan.observability_banking_lab.config;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Искусственные неисправности лаборатории: ошибки и задержки. По умолчанию все выключены,
 * каждая включается своим свойством: {@code app.faults.rate} (0.025 = 2,5% ошибок),
 * {@code app.faults.db-read-delay-ms} и {@code app.faults.db-transfer-delay-ms} (медленный SQL).
 * Неисправности самого приложения — в {@link AppFaultsConfig}.
 */
@Component
public class FaultInjector {

	private static final Logger log = LoggerFactory.getLogger(FaultInjector.class);

	/**
	 * Объявления о включённых неисправностях при старте. Отдельный logger, чтобы слепой разбор
	 * мог их скрыть ({@code logging.level.lab.faults.startup=error}) и не подсказывать ответ.
	 */
	static final Logger startup = LoggerFactory.getLogger("lab.faults.startup");

	private static final List<HttpStatus> STATUSES = List.of(
			HttpStatus.BAD_REQUEST, HttpStatus.CONFLICT, HttpStatus.TOO_MANY_REQUESTS,
			HttpStatus.INTERNAL_SERVER_ERROR, HttpStatus.BAD_GATEWAY,
			HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT);

	private final double rate;

	private final JdbcClient jdbc;

	private final int readDelayMs;

	private final int transferDelayMs;

	FaultInjector(@Value("${app.faults.rate:0}") double rate,
			@Value("${app.faults.db-read-delay-ms:0}") int readDelayMs,
			@Value("${app.faults.db-transfer-delay-ms:0}") int transferDelayMs,
			JdbcClient jdbc) {
		this.jdbc = jdbc;
		this.readDelayMs = checkDelay("app.faults.db-read-delay-ms", readDelayMs);
		this.transferDelayMs = checkDelay("app.faults.db-transfer-delay-ms", transferDelayMs);
		if (rate < 0 || rate > 1) {
			throw new IllegalArgumentException("app.faults.rate должен быть от 0 до 1: " + rate);
		}
		this.rate = rate;
		if (rate > 0) {
			startup.warn("Включены искусственные ошибки, доля запросов: {}", rate);
		}
	}

	/** Медленный запрос на чтение: занимает соединение из пула на заданное время. */
	public void slowRead() {
		sleepInDatabase(readDelayMs);
	}

	/** Медленный запрос внутри транзакции перевода; вызывается до блокировки счетов. */
	public void slowTransfer() {
		sleepInDatabase(transferDelayMs);
	}

	private void sleepInDatabase(int ms) {
		if (ms > 0) {
			jdbc.sql("SELECT pg_sleep(:seconds)").param("seconds", ms / 1000.0).query((rs, row) -> row).single();
		}
	}

	static int checkDelay(String property, int ms) {
		if (ms < 0 || ms > 10_000) {
			throw new IllegalArgumentException(property + " должен быть от 0 до 10000: " + ms);
		}
		if (ms > 0) {
			startup.warn("Включена искусственная задержка {}: {} мс", property, ms);
		}
		return ms;
	}

	/** С заданной вероятностью прерывает запрос случайной ошибкой 4xx или 5xx. */
	public void maybeFail() {
		ThreadLocalRandom random = ThreadLocalRandom.current();
		if (random.nextDouble() < rate) {
			HttpStatus status = STATUSES.get(random.nextInt(STATUSES.size()));
			// Как настоящие: серверные ошибки — ERROR, клиентские — WARN
			(status.is5xxServerError() ? log.atError() : log.atWarn())
					.addKeyValue("status", status.value())
					.log("Искусственная ошибка");
			throw new ResponseStatusException(status, "Искусственная ошибка лаборатории");
		}
	}

}
