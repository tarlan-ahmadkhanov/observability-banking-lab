#!/bin/sh
# Держит блокировку строк первых ACCOUNTS счетов SECONDS секунд и откатывает транзакцию.
# Данные не меняются. Переводы с этими счетами всё это время ждут.
# Использование: ./faults/lock-rows.sh [секунды, до 60] [число счетов]
set -eu
seconds=${1:-20}
accounts=${2:-1000}
case "$seconds$accounts" in
	*[!0-9]*) echo "нужны целые числа" >&2; exit 2 ;;
esac
[ "$seconds" -le 60 ] || { echo "не дольше 60 секунд" >&2; exit 2; }
root=$(cd "$(dirname "$0")/.." && pwd)

docker compose --project-directory "$root" exec -T -e PGAPPNAME=lab-lock postgres \
	sh -c 'exec psql -q -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1' <<SQL
BEGIN;
SELECT count(*) AS locked FROM (SELECT id FROM accounts WHERE id <= $accounts ORDER BY id FOR UPDATE) AS rows;
SELECT pg_sleep($seconds);
ROLLBACK;
SQL
