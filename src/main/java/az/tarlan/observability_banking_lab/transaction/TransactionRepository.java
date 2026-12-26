package az.tarlan.observability_banking_lab.transaction;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class TransactionRepository {

	private final JdbcClient jdbc;

	TransactionRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Пара записей платежа: списание у отправителя и зачисление получателю. */
	public void recordPayment(UUID paymentId, long sourceAccountId, long destinationAccountId, BigDecimal amount) {
		jdbc.sql("""
				INSERT INTO transactions (payment_id, account_id, type, amount)
				VALUES (:paymentId, :source, 'DEBIT', :amount),
				       (:paymentId, :destination, 'CREDIT', :amount)
				""")
				.param("paymentId", paymentId)
				.param("source", sourceAccountId)
				.param("destination", destinationAccountId)
				.param("amount", amount)
				.update();
	}

	/** История счёта от новых к старым; id даёт стабильный порядок при равном времени. */
	public List<Transaction> findByAccountId(long accountId, int limit, long offset) {
		return jdbc.sql("""
				SELECT id, payment_id, type, amount, created_at
				FROM transactions
				WHERE account_id = :accountId
				ORDER BY created_at DESC, id DESC
				LIMIT :limit OFFSET :offset
				""")
				.param("accountId", accountId)
				.param("limit", limit)
				.param("offset", offset)
				.query(Transaction.class)
				.list();
	}

}
