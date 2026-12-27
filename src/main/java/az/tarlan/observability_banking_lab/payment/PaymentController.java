package az.tarlan.observability_banking_lab.payment;

import java.net.URI;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import az.tarlan.observability_banking_lab.account.AccountNotFoundException;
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

	/** Считаем после выхода из транзакции: откатившийся платёж не попадёт в completed. */
	private TransferResult transferAndCount(PaymentRequest request, String idempotencyKey) {
		try {
			TransferResult result = payments.transfer(request, idempotencyKey);
			metrics.record(result.replayed() ? PaymentOutcome.REPLAYED : PaymentOutcome.COMPLETED);
			return result;
		}
		catch (PaymentException ex) {
			metrics.record(ex.outcome());
			throw ex;
		}
		catch (AccountNotFoundException ex) {
			metrics.record(PaymentOutcome.ACCOUNT_NOT_FOUND);
			throw ex;
		}
		catch (RuntimeException ex) {
			metrics.record(PaymentOutcome.ERROR);
			throw ex;
		}
	}

	@GetMapping("/{id}")
	Payment get(@PathVariable UUID id) {
		return payments.get(id);
	}

}
