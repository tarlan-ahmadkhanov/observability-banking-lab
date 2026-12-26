package az.tarlan.observability_banking_lab.payment;

/** Сохранённый платёж вместе с отпечатком запроса, который его создал. */
record StoredPayment(Payment payment, String requestHash) {
}
