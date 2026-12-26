-- Тестовые данные лаборатории и одновременно сброс к исходному состоянию.
-- ВНИМАНИЕ: удаляет все счета, платежи и транзакции.
--
-- Результат воспроизводим: идентификаторы и даты вычисляются по номеру строки,
-- случайные счета и суммы задаются setseed.
-- Начальный баланс каждого счёта 10 000.00 EUR; то же значение использует verify.sql.

BEGIN;

-- Порядок вызовов random() не должен зависеть от параллельного плана
SET LOCAL max_parallel_workers_per_gather = 0;

TRUNCATE transactions, payments, accounts RESTART IDENTITY;

SELECT setseed(0.42);

-- 500 000 платежей: получатель всегда отличается от отправителя, сумма 1.00–100.00
CREATE TEMPORARY TABLE seed_payments ON COMMIT DROP AS
SELECT n,
       source_id,
       1 + (source_id - 1 + shift) % 10000 AS destination_id,
       amount,
       TIMESTAMPTZ '2026-01-01 00:00:00+00' + n * INTERVAL '60 seconds' AS created_at
FROM (
    SELECT n,
           1 + floor(random() * 10000)::BIGINT AS source_id,
           1 + floor(random() * 9999)::BIGINT  AS shift,
           (100 + floor(random() * 9901))::NUMERIC(19,2) / 100 AS amount
    FROM generate_series(1, 500000) AS n
) AS generated;

-- 10 000 счетов; баланс = начальный + зачисления - списания
INSERT INTO accounts (id, balance, created_at)
SELECT account.id,
       10000.00 + COALESCE(movement.delta, 0),
       TIMESTAMPTZ '2025-12-01 00:00:00+00'
FROM generate_series(1, 10000) AS account (id)
LEFT JOIN (
    SELECT account_id, SUM(delta) AS delta
    FROM (
        SELECT source_id AS account_id, -amount AS delta FROM seed_payments
        UNION ALL
        SELECT destination_id, amount FROM seed_payments
    ) AS movements
    GROUP BY account_id
) AS movement ON movement.account_id = account.id;

-- Явные ID не сдвигают identity, поэтому выставляем её сами
SELECT setval(pg_get_serial_sequence('accounts', 'id'), 10000);

INSERT INTO payments (id, source_account_id, destination_account_id, amount, currency,
                      status, idempotency_key, request_hash, created_at)
SELECT md5('payment-' || n)::UUID,
       source_id,
       destination_id,
       amount,
       'EUR',
       'COMPLETED',
       'seed-' || n,
       encode(sha256(convert_to('seed-' || n, 'UTF8')), 'hex'),
       created_at
FROM seed_payments
ORDER BY n;

-- 1 000 000 транзакций: по паре DEBIT/CREDIT на платёж
INSERT INTO transactions (id, payment_id, account_id, type, amount, created_at)
SELECT md5(entry.type || '-' || p.n)::UUID,
       md5('payment-' || p.n)::UUID,
       entry.account_id,
       entry.type,
       p.amount,
       p.created_at
FROM seed_payments AS p
CROSS JOIN LATERAL (
    VALUES ('DEBIT', p.source_id), ('CREDIT', p.destination_id)
) AS entry (type, account_id)
ORDER BY p.n;

COMMIT;

-- Одинаковое состояние статистики и диска перед прогоном
VACUUM ANALYZE accounts, payments, transactions;
CHECKPOINT;
