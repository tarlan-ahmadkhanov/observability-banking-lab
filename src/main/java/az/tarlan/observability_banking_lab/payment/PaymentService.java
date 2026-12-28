package az.tarlan.observability_banking_lab.payment;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import az.tarlan.observability_banking_lab.account.Account;
import az.tarlan.observability_banking_lab.account.AccountNotFoundException;
import az.tarlan.observability_banking_lab.account.AccountRepository;
import az.tarlan.observability_banking_lab.config.FaultInjector;
import az.tarlan.observability_banking_lab.transaction.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class PaymentService {

	private final AccountRepository accounts;

	private final PaymentRepository payments;

	private final TransactionRepository transactions;

	private final FaultInjector faults;

	PaymentService(AccountRepository accounts, PaymentRepository payments, TransactionRepository transactions,
			FaultInjector faults) {
		this.accounts = accounts;
		this.payments = payments;
		this.transactions = transactions;
		this.faults = faults;
	}

	/**
	 * Всё или ничего: любое исключение откатывает балансы, платёж и записи.
	 * <p>
	 * Идемпотентность опирается на READ COMMITTED: ключ действует в пределах счёта отправителя,
	 * поэтому одновременный дубль ждёт блокировку этого счёта и после неё видит уже
	 * зафиксированный платёж. Уникальное ограничение в БД — страховка.
	 */
	@Transactional(isolation = Isolation.READ_COMMITTED)
	TransferResult transfer(PaymentRequest request, String idempotencyKey) {
		long sourceId = request.sourceAccountId();
		long destinationId = request.destinationAccountId();
		if (sourceId == destinationId) {
			throw PaymentException.sameAccount();
		}
		BigDecimal amount = request.amount().setScale(2);

		String requestHash = hash(sourceId, destinationId, amount, request.currency());

		// До блокировки: медленный запрос занимает соединение, но не задерживает чужие переводы
		faults.slowTransfer();
		// Всё ниже выполняется под блокировкой, баланс не изменится до конца транзакции
		List<Account> locked = accounts.lockByIds(sourceId, destinationId);
		// Раньше проверок счетов: повтор получает прежний результат, даже если средства уже кончились
		Optional<StoredPayment> previous = payments.findByIdempotencyKey(sourceId, idempotencyKey);
		if (previous.isPresent()) {
			if (!previous.get().requestHash().equals(requestHash)) {
				throw PaymentException.rejected(PaymentOutcome.KEY_CONFLICT, "Idempotency-Key уже использован с другим запросом");
			}
			return new TransferResult(previous.get().payment(), true);
		}
		Account source = find(locked, sourceId);
		Account destination = find(locked, destinationId);
		requireUsable(source, request.currency());
		requireUsable(destination, request.currency());
		if (source.balance().compareTo(amount) < 0) {
			throw PaymentException.rejected(PaymentOutcome.INSUFFICIENT_FUNDS, "Недостаточно средств на счёте " + sourceId);
		}

		accounts.addToBalance(sourceId, amount.negate());
		accounts.addToBalance(destinationId, amount);
		Payment payment = payments.insertCompleted(sourceId, destinationId, amount, request.currency(),
				idempotencyKey, requestHash);
		transactions.recordPayment(payment.paymentId(), sourceId, destinationId, amount);
		// В конце транзакции: ошибка откатывает уже сделанные изменения
		faults.maybeFail();
		return new TransferResult(payment, false);
	}

	Payment get(UUID id) {
		faults.maybeFail();
		faults.slowRead();
		return payments.findById(id).orElseThrow(() -> PaymentException.notFound(id));
	}

	private static Account find(List<Account> accounts, long id) {
		return accounts.stream()
				.filter(account -> account.id() == id)
				.findFirst()
				.orElseThrow(() -> new AccountNotFoundException(id));
	}

	private static void requireUsable(Account account, String currency) {
		if (!"ACTIVE".equals(account.status())) {
			throw PaymentException.rejected(PaymentOutcome.ACCOUNT_BLOCKED, "Счёт " + account.id() + " заблокирован");
		}
		if (!account.currency().equals(currency)) {
			throw PaymentException.rejected(PaymentOutcome.CURRENCY_MISMATCH, "Валюта счёта " + account.id() + " — " + account.currency());
		}
	}

	/** Отпечаток содержимого запроса; сумма уже приведена к двум знакам. */
	private static String hash(long sourceId, long destinationId, BigDecimal amount, String currency) {
		String canonical = sourceId + "|" + destinationId + "|" + amount.toPlainString() + "|" + currency;
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
