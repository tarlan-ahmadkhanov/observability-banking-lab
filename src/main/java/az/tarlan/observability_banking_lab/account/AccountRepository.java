package az.tarlan.observability_banking_lab.account;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {

	private final JdbcClient jdbc;

	AccountRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<Account> findById(long id) {
		return jdbc.sql("SELECT id, currency, balance, status FROM accounts WHERE id = :id")
				.param("id", id)
				.query(Account.class)
				.optional();
	}

	/**
	 * Блокирует строки до конца транзакции. ORDER BY задаёт одинаковый порядок блокировок
	 * для встречных переводов и так защищает от deadlock.
	 */
	public List<Account> lockByIds(long first, long second) {
		return jdbc.sql("""
				SELECT id, currency, balance, status FROM accounts
				WHERE id IN (:first, :second)
				ORDER BY id
				FOR UPDATE
				""")
				.param("first", first)
				.param("second", second)
				.query(Account.class)
				.list();
	}

	/** Отрицательная сумма списывает. Вызывать только после lockByIds. */
	public void addToBalance(long id, BigDecimal delta) {
		jdbc.sql("UPDATE accounts SET balance = balance + :delta WHERE id = :id")
				.param("delta", delta)
				.param("id", id)
				.update();
	}

	public boolean existsById(long id) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM accounts WHERE id = :id)")
				.param("id", id)
				.query(Boolean.class)
				.single();
	}

}
