package az.tarlan.observability_banking_lab.transaction;

import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class TransactionRepository {

	private final JdbcClient jdbc;

	TransactionRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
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
