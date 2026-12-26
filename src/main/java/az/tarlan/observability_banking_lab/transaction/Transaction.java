package az.tarlan.observability_banking_lab.transaction;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record Transaction(UUID id, UUID paymentId, String type, BigDecimal amount, OffsetDateTime createdAt) {
}
