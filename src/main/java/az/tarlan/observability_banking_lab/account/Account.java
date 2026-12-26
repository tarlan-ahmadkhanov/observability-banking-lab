package az.tarlan.observability_banking_lab.account;

import java.math.BigDecimal;

public record Account(long id, String currency, BigDecimal balance, String status) {
}
