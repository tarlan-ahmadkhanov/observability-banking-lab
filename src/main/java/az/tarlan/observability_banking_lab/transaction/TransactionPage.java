package az.tarlan.observability_banking_lab.transaction;

import java.util.List;

/** Без общего числа записей: COUNT по всей истории дорожает вместе с ней. */
public record TransactionPage(List<Transaction> items, int page, int size, boolean hasNext) {
}
