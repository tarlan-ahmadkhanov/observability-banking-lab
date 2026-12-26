package az.tarlan.observability_banking_lab.payment;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

record PaymentRequest(
		@NotNull Long sourceAccountId,
		@NotNull Long destinationAccountId,
		@NotNull @Positive @Digits(integer = 17, fraction = 2) BigDecimal amount,
		@NotBlank String currency) {
}
