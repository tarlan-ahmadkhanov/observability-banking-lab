package az.tarlan.observability_banking_lab.transaction;

import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import az.tarlan.observability_banking_lab.account.AccountNotFoundException;
import az.tarlan.observability_banking_lab.account.AccountRepository;
import az.tarlan.observability_banking_lab.config.FaultInjector;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TransactionController {

	private final AccountRepository accounts;

	private final TransactionRepository transactions;

	private final FaultInjector faults;

	TransactionController(AccountRepository accounts, TransactionRepository transactions,
			FaultInjector faults) {
		this.faults = faults;
		this.accounts = accounts;
		this.transactions = transactions;
	}

	@GetMapping("/api/v1/accounts/{id}/transactions")
	TransactionPage history(@PathVariable long id,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		faults.maybeFail();
		faults.slowRead();
		if (!accounts.existsById(id)) {
			throw new AccountNotFoundException(id);
		}
		// Одна лишняя запись показывает, есть ли следующая страница
		List<Transaction> found = transactions.findByAccountId(id, size + 1, (long) page * size);
		boolean hasNext = found.size() > size;
		return new TransactionPage(hasNext ? found.subList(0, size) : found, page, size, hasNext);
	}

}
