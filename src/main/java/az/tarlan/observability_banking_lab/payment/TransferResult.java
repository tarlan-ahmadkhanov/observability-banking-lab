package az.tarlan.observability_banking_lab.payment;

/** replayed — повтор: платёж создан раньше, деньги сейчас не переводились. */
record TransferResult(Payment payment, boolean replayed) {
}
