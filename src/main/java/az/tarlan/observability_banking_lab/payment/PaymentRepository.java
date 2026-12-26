package az.tarlan.observability_banking_lab.payment;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PaymentRepository {

	private static final String COLUMNS = """
			id AS payment_id, status, amount, currency, source_account_id, destination_account_id, created_at""";

	private final JdbcClient jdbc;

	PaymentRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Payment insertCompleted(long sourceAccountId, long destinationAccountId, BigDecimal amount, String currency,
			String idempotencyKey, String requestHash) {
		return jdbc.sql("""
				INSERT INTO payments (source_account_id, destination_account_id, amount, currency,
				                      status, idempotency_key, request_hash)
				VALUES (:source, :destination, :amount, :currency, 'COMPLETED', :key, :hash)
				RETURNING\s""" + COLUMNS)
				.param("source", sourceAccountId)
				.param("destination", destinationAccountId)
				.param("amount", amount)
				.param("currency", currency)
				.param("key", idempotencyKey)
				.param("hash", requestHash)
				.query(Payment.class)
				.single();
	}

	Optional<Payment> findById(UUID id) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM payments WHERE id = :id")
				.param("id", id)
				.query(Payment.class)
				.optional();
	}

}
