package az.tarlan.observability_banking_lab.payment;

import java.util.EnumMap;
import java.util.Map;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
class PaymentMetrics {

	private final Map<PaymentOutcome, Counter> counters = new EnumMap<>(PaymentOutcome.class);

	/** Все счётчики создаются сразу с нулём: иначе rate() в Prometheus пропустит первое событие. */
	PaymentMetrics(MeterRegistry registry) {
		for (PaymentOutcome outcome : PaymentOutcome.values()) {
			counters.put(outcome, Counter.builder("payments")
					.description("Запросы на платёж по результату")
					.tag("result", outcome.tag())
					.register(registry));
		}
	}

	void record(PaymentOutcome outcome) {
		counters.get(outcome).increment();
	}

}
