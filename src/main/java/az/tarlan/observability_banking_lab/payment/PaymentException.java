package az.tarlan.observability_banking_lab.payment;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

class PaymentException extends ErrorResponseException {

	private final PaymentOutcome outcome;

	private PaymentException(HttpStatus status, PaymentOutcome outcome, String detail) {
		super(status, ProblemDetail.forStatusAndDetail(status, detail), null);
		this.outcome = outcome;
	}

	/** Причина отказа для метрики; null, если это не отказ в платеже. */
	PaymentOutcome outcome() {
		return outcome;
	}

	static PaymentException sameAccount() {
		return new PaymentException(HttpStatus.BAD_REQUEST, PaymentOutcome.SAME_ACCOUNT, "Нельзя перевести на тот же счёт");
	}

	static PaymentException notFound(Object paymentId) {
		return new PaymentException(HttpStatus.NOT_FOUND, null, "Платёж " + paymentId + " не найден");
	}

	static PaymentException rejected(PaymentOutcome outcome, String detail) {
		return new PaymentException(HttpStatus.UNPROCESSABLE_CONTENT, outcome, detail);
	}

}
