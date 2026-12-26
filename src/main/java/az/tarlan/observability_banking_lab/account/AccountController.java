package az.tarlan.observability_banking_lab.account;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts/{id}")
class AccountController {

	private final AccountRepository accounts;

	AccountController(AccountRepository accounts) {
		this.accounts = accounts;
	}

	@GetMapping
	Account account(@PathVariable long id) {
		return accounts.findById(id).orElseThrow(() -> new AccountNotFoundException(id));
	}

	@GetMapping("/balance")
	AccountBalance balance(@PathVariable long id) {
		Account account = account(id);
		return new AccountBalance(account.id(), account.balance(), account.currency());
	}

}
