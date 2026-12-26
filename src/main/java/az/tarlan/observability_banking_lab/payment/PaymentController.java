package az.tarlan.observability_banking_lab.payment;

import java.net.URI;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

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

	PaymentController(PaymentService payments) {
		this.payments = payments;
	}

	@PostMapping
	ResponseEntity<Payment> create(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String idempotencyKey,
			@RequestBody @Valid PaymentRequest request) {
		TransferResult result = payments.transfer(request, idempotencyKey);
		Payment payment = result.payment();
		if (result.replayed()) {
			return ResponseEntity.ok(payment);
		}
		return ResponseEntity.created(URI.create("/api/v1/payments/" + payment.paymentId())).body(payment);
	}

	@GetMapping("/{id}")
	Payment get(@PathVariable UUID id) {
		return payments.get(id);
	}

}
