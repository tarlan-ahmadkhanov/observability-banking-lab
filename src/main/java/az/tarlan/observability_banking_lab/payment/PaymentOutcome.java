package az.tarlan.observability_banking_lab.payment;

import java.util.Locale;

/** Значения тега result счётчика payments. Набор ограничен: каждое значение — отдельный временной ряд. */
enum PaymentOutcome {

	COMPLETED, REPLAYED, SAME_ACCOUNT, ACCOUNT_NOT_FOUND, ACCOUNT_BLOCKED, CURRENCY_MISMATCH, INSUFFICIENT_FUNDS,
	KEY_CONFLICT, ERROR;

	String tag() {
		return name().toLowerCase(Locale.ROOT);
	}

}
