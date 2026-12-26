package az.tarlan.observability_banking_lab.payment;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

class PaymentException extends ErrorResponseException {

	private PaymentException(HttpStatus status, String detail) {
		super(status, ProblemDetail.forStatusAndDetail(status, detail), null);
	}

	static PaymentException sameAccount() {
		return new PaymentException(HttpStatus.BAD_REQUEST, "Нельзя перевести на тот же счёт");
	}

	static PaymentException notFound(Object paymentId) {
		return new PaymentException(HttpStatus.NOT_FOUND, "Платёж " + paymentId + " не найден");
	}

	static PaymentException rejected(String detail) {
		return new PaymentException(HttpStatus.UNPROCESSABLE_CONTENT, detail);
	}

}
