package az.tarlan.observability_banking_lab.account;

import java.math.BigDecimal;

public record AccountBalance(long accountId, BigDecimal balance, String currency) {
}
