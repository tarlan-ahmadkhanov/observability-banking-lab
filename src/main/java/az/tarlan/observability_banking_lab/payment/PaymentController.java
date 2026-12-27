package az.tarlan.observability_banking_lab.payment;

import java.net.URI;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import az.tarlan.observability_banking_lab.account.AccountNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
class PaymentController {

	private static final Logger log = LoggerFactory.getLogger(PaymentController.class);

	private final PaymentService payments;

	private final PaymentMetrics metrics;

	PaymentController(PaymentService payments, PaymentMetrics metrics) {
		this.payments = payments;
		this.metrics = metrics;
	}

	@PostMapping
	ResponseEntity<Payment> create(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String idempotencyKey,
			@RequestBody @Valid PaymentRequest request) {
		TransferResult result = transferAndCount(request, idempotencyKey);
		Payment payment = result.payment();
		if (result.replayed()) {
			return ResponseEntity.ok(payment);
		}
		return ResponseEntity.created(URI.create("/api/v1/payments/" + payment.paymentId())).body(payment);
	}

	/**
	 * Метрика и лог — после выхода из транзакции: откатившийся платёж не попадёт в выполненные.
	 * В лог идут только ID: суммы, балансы и Idempotency-Key не пишем.
	 */
	private TransferResult transferAndCount(PaymentRequest request, String idempotencyKey) {
		try {
			TransferResult result = payments.transfer(request, idempotencyKey);
			PaymentOutcome outcome = result.replayed() ? PaymentOutcome.REPLAYED : PaymentOutcome.COMPLETED;
			metrics.record(outcome);
			withAccounts(log.atInfo(), request)
					.addKeyValue("paymentId", result.payment().paymentId().toString())
					.log(result.replayed() ? "Платёж повторён" : "Платёж выполнен");
			return result;
		}
		catch (PaymentException ex) {
			rejected(request, ex.outcome());
			throw ex;
		}
		catch (AccountNotFoundException ex) {
			rejected(request, PaymentOutcome.ACCOUNT_NOT_FOUND);
			throw ex;
		}
		catch (RuntimeException ex) {
			metrics.record(PaymentOutcome.ERROR);
			// Стек пишет ApiExceptionHandler, здесь только бизнес-событие
			withAccounts(log.atWarn(), request)
					.addKeyValue("reason", PaymentOutcome.ERROR.tag())
					.log("Платёж не выполнен");
			throw ex;
		}
	}

	private void rejected(PaymentRequest request, PaymentOutcome outcome) {
		metrics.record(outcome);
		withAccounts(log.atWarn(), request)
				.addKeyValue("reason", outcome.tag())
				.log("Платёж отклонён");
	}

	private static LoggingEventBuilder withAccounts(LoggingEventBuilder event, PaymentRequest request) {
		return event.addKeyValue("sourceAccountId", request.sourceAccountId())
				.addKeyValue("destinationAccountId", request.destinationAccountId());
	}

	@GetMapping("/{id}")
	Payment get(@PathVariable UUID id) {
		return payments.get(id);
	}

}
