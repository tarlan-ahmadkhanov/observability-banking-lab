package az.tarlan.observability_banking_lab.account;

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

	public boolean existsById(long id) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM accounts WHERE id = :id)")
				.param("id", id)
				.query(Boolean.class)
				.single();
	}

}
