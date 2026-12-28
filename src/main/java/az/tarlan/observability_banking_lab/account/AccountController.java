package az.tarlan.observability_banking_lab.account;

import az.tarlan.observability_banking_lab.config.FaultInjector;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts/{id}")
class AccountController {

	private final AccountRepository accounts;

	private final FaultInjector faults;

	AccountController(AccountRepository accounts, FaultInjector faults) {
		this.accounts = accounts;
		this.faults = faults;
	}

	@GetMapping
	Account account(@PathVariable long id) {
		faults.maybeFail();
		faults.slowRead();
		return accounts.findById(id).orElseThrow(() -> new AccountNotFoundException(id));
	}

	@GetMapping("/balance")
	AccountBalance balance(@PathVariable long id) {
		Account account = account(id);
		return new AccountBalance(account.id(), account.balance(), account.currency());
	}

}
