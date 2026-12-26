#!/bin/sh
# Пересоздаёт тестовые данные в БД из Docker Compose и проверяет инварианты.
# ВНИМАНИЕ: все счета, платежи и транзакции будут удалены.
# Схема должна существовать: хотя бы раз запустите приложение.
set -eu

root=$(cd "$(dirname "$0")/.." && pwd)

run_sql() {
	docker compose --project-directory "$root" exec -T postgres \
		sh -c 'exec psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1' < "$1"
}

# --verify-only: только проверить инварианты, данные не трогать
if [ "${1:-}" != "--verify-only" ]; then
	run_sql "$root/db/seed.sql"
fi
run_sql "$root/db/verify.sql"
