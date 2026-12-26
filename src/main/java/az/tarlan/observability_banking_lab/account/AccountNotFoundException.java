package az.tarlan.observability_banking_lab.account;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** Отдаётся клиенту как 404 в формате ProblemDetail. */
public class AccountNotFoundException extends ErrorResponseException {

	public AccountNotFoundException(long accountId) {
		super(HttpStatus.NOT_FOUND,
				ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Счёт " + accountId + " не найден"),
				null);
	}

}
