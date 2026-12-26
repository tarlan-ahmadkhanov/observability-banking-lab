-- Проверка финансовых инвариантов. Только читает данные.
-- Годится и после нагрузочного прогона: завершается ошибкой при любом нарушении.

DO $$
DECLARE
    violations BIGINT;
BEGIN
    IF (SELECT COALESCE(SUM(amount) FILTER (WHERE type = 'DEBIT'), 0)
             <> COALESCE(SUM(amount) FILTER (WHERE type = 'CREDIT'), 0)
        FROM transactions) THEN
        RAISE EXCEPTION 'сумма DEBIT не равна сумме CREDIT';
    END IF;

    SELECT COUNT(*) INTO violations FROM accounts WHERE balance < 0;
    IF violations > 0 THEN
        RAISE EXCEPTION 'счетов с отрицательным балансом: %', violations;
    END IF;

    -- У каждого платежа ровно один DEBIT отправителя и один CREDIT получателя на сумму платежа
    SELECT COUNT(*) INTO violations
    FROM (
        SELECT p.id
        FROM payments p
        LEFT JOIN transactions t ON t.payment_id = p.id
        GROUP BY p.id
        HAVING COUNT(t.id) <> 2
            OR COUNT(*) FILTER (WHERE t.type = 'DEBIT'
                                  AND t.account_id = p.source_account_id
                                  AND t.amount = p.amount) <> 1
            OR COUNT(*) FILTER (WHERE t.type = 'CREDIT'
                                  AND t.account_id = p.destination_account_id
                                  AND t.amount = p.amount) <> 1
    ) AS broken;
    IF violations > 0 THEN
        RAISE EXCEPTION 'платежей с неверными записями: %', violations;
    END IF;

    -- Баланс сходится с историей (начальный баланс из seed.sql)
    SELECT COUNT(*) INTO violations
    FROM accounts a
    LEFT JOIN (
        SELECT account_id,
               SUM(CASE type WHEN 'CREDIT' THEN amount ELSE -amount END) AS delta
        FROM transactions
        GROUP BY account_id
    ) AS history ON history.account_id = a.id
    WHERE a.balance <> 10000.00 + COALESCE(history.delta, 0);
    IF violations > 0 THEN
        RAISE EXCEPTION 'счетов, где баланс не сходится с историей: %', violations;
    END IF;
END
$$;

-- Сводка и отпечаток данных: после одинакового заполнения значения совпадают
SELECT (SELECT COUNT(*) FROM accounts)     AS accounts,
       (SELECT COUNT(*) FROM payments)     AS payments,
       (SELECT COUNT(*) FROM transactions) AS transactions,
       (SELECT SUM(balance) FROM accounts) AS total_balance,
       (SELECT SUM(amount) FROM payments)  AS total_paid,
       (SELECT md5(string_agg(id || ':' || balance, ',' ORDER BY id)) FROM accounts) AS balances_md5,
       (SELECT md5(string_agg(id || ':' || source_account_id || ':' || destination_account_id || ':' || amount, ',' ORDER BY id))
        FROM payments) AS payments_md5;
