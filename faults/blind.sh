#!/bin/sh
# Слепой разбор: включает случайную неисправность под нагрузкой и не говорит какую.
# ВНИМАНИЕ: удаляет все счета, платежи и транзакции лаборатории и перезапускает приложение.
# Использование:
#   ./faults/blind.sh          запустить (MINUTES=8 минут нагрузки, Ctrl+C — остановить раньше)
#   ./faults/blind.sh answer   показать, что было включено
set -u
cd "$(dirname "$0")/.." || exit 1
secret=gatling/target/blind/answer

if [ "${1:-}" = answer ]; then
	[ -f "$secret" ] || { echo "ещё не было ни одного запуска" >&2; exit 1; }
	base64 -d <"$secret"
	exit 0
fi

if [ -z "${CAFFEINATED:-}" ] && command -v caffeinate >/dev/null; then
	CAFFEINATED=1 exec caffeinate -i "$0" "$@"
fi

MINUTES=${MINUTES:-8}
RPS=${RPS:-50}
mkdir -p gatling/target/blind
all="--profile metrics --profile logs --profile traces --profile infra"

clear_faults() {
	unset FAULT_RATE FAULT_DB_READ_DELAY_MS FAULT_DB_TRANSFER_DELAY_MS FAULT_APP_DELAY_MS \
		FAULT_APP_CPU_MS FAULT_APP_MEMORY_MB FAULT_ANNOUNCE DB_POOL_SIZE
}

# Случайное число от 0 до $1-1
random() { echo $(($(od -An -N2 -tu2 /dev/urandom) % $1)); }

previous_tracing=$(docker compose exec -T app printenv OTEL_JAVAAGENT_ENABLED 2>/dev/null || echo false)

lock_pid=""
restore() {
	trap '' INT TERM HUP
	echo "восстанавливаю настройки из .env"
	if [ -n "$lock_pid" ]; then kill "$lock_pid" 2>/dev/null; fi
	docker compose exec -T postgres sh -c 'psql -q -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atc "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE application_name = '\''lab-lock'\''"' >/dev/null 2>&1
	clear_faults
	TRACING=$previous_tracing docker compose up -d --wait --no-deps --force-recreate app >gatling/target/blind/compose.log 2>&1
	./db/reset-data.sh --verify-only >gatling/target/blind/verify.log 2>&1 && echo "инварианты выполняются" || echo "ИНВАРИАНТЫ НАРУШЕНЫ"
	./db/reset-data.sh >/dev/null
	echo "ответ: ./faults/blind.sh answer"
}
trap restore EXIT
trap 'exit 130' INT TERM HUP

clear_faults
export FAULT_RATE=0 FAULT_ANNOUNCE=error
lock=""
# BLIND_FAULT задаёт неисправность явно: только для проверки самого скрипта
case "${BLIND_FAULT:-$(random 6)}" in
	0 | slow-read) ms=$((60 + $(random 8) * 10)); export FAULT_DB_READ_DELAY_MS=$ms; answer="медленный SQL на чтении, $ms мс (FAULT_DB_READ_DELAY_MS)" ;;
	1 | slow-transfer) ms=$((150 + $(random 10) * 20)); export FAULT_DB_TRANSFER_DELAY_MS=$ms; answer="медленный SQL в переводе, $ms мс (FAULT_DB_TRANSFER_DELAY_MS)" ;;
	2 | app-delay) ms=$((60 + $(random 8) * 10)); export FAULT_APP_DELAY_MS=$ms; answer="задержка приложения, $ms мс (FAULT_APP_DELAY_MS)" ;;
	3 | lock) lock=yes; seconds=$((10 + $(random 6))); answer="блокировка 1000 счетов на $seconds с раз в минуту" ;;
	4 | errors) rate=0.0$((3 + $(random 6))); export FAULT_RATE=$rate; answer="искусственные ошибки, доля $rate (FAULT_RATE)" ;;
	5 | cpu) ms=$((42 + $(random 4) * 3)); export FAULT_APP_CPU_MS=$ms; answer="вычисления в приложении, $ms мс CPU на запрос (FAULT_APP_CPU_MS)" ;;
	*) echo "неизвестная неисправность" >&2; exit 2 ;;
esac
echo "$answer" | base64 >"$secret"

echo "готовлю лабораторию..."
TRACING=true docker compose $all up -d --wait >gatling/target/blind/compose.log 2>&1 || { echo "не запустилось, см. gatling/target/blind/compose.log" >&2; exit 1; }
TRACING=true docker compose up -d --wait --no-deps --force-recreate app >gatling/target/blind/compose.log 2>&1 || { echo "приложение не запустилось" >&2; exit 1; }
./db/reset-data.sh >/dev/null || exit 1

start=$(date +%s)
echo
echo "неисправность включена, нагрузка идёт $MINUTES мин. Начало: $(date +%T)"
echo "  http://localhost:3000/d/red?from=${start}000&to=now&refresh=10s"
echo "Дашборды: RED, JVM, Пулы, PostgreSQL, Контейнеры, Логи; трассы — Explore → Tempo."
echo "Первые полминуты — разгон и прогрев, по ним выводы не делайте."

if [ -n "$lock" ]; then
	(while sleep 45; do ./faults/lock-rows.sh "$seconds" 1000 >gatling/target/blind/lock.log 2>&1; done) &
	lock_pid=$!
fi
./mvnw -B -f gatling/pom.xml gatling:test -Dgatling.simulationClass=banking.MixedSimulation \
	-Drps="$RPS" -DrampSeconds=20 -DdurationSeconds=$((MINUTES * 60)) -DmaxFailedPercent=100 >gatling/target/blind/gatling.log 2>&1 ||
	echo "Gatling не запустился, см. gatling/target/blind/gatling.log" >&2
echo "нагрузка закончилась: $(date +%T). Дашборды сохраняют этот интервал."
