package az.tarlan.observability_banking_lab.payment;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

record Payment(UUID paymentId, String status, BigDecimal amount, String currency,
		long sourceAccountId, long destinationAccountId, OffsetDateTime createdAt) {
}
