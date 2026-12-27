package az.tarlan.observability_banking_lab.config;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Искусственные ошибки для лаборатории: чтобы на дашбордах и в логах было что разбирать.
 * По умолчанию выключены, доля задаётся свойством {@code app.faults.rate} (0.025 = 2,5%).
 */
@Component
public class FaultInjector {

	private static final Logger log = LoggerFactory.getLogger(FaultInjector.class);

	private static final List<HttpStatus> STATUSES = List.of(
			HttpStatus.BAD_REQUEST, HttpStatus.CONFLICT, HttpStatus.TOO_MANY_REQUESTS,
			HttpStatus.INTERNAL_SERVER_ERROR, HttpStatus.BAD_GATEWAY,
			HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT);

	private final double rate;

	FaultInjector(@Value("${app.faults.rate:0}") double rate) {
		if (rate < 0 || rate > 1) {
			throw new IllegalArgumentException("app.faults.rate должен быть от 0 до 1: " + rate);
		}
		this.rate = rate;
		if (rate > 0) {
			log.warn("Включены искусственные ошибки, доля запросов: {}", rate);
		}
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
