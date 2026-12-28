#!/bin/sh
# Эксперимент с неисправностью: контрольный прогон, прогон с одной изменённой переменной,
# восстановление настроек из .env и проверка инвариантов.
# ВНИМАНИЕ: удаляет все счета, платежи и транзакции лаборатории и перезапускает приложение.
# Использование: ./faults/experiment.sh <имя>. Параметры: RPS=50 WARMUP=45 DURATION=90
set -u

# Не даём ноутбуку заснуть (закрытая крышка всё равно усыпит)
if [ -z "${CAFFEINATED:-}" ] && command -v caffeinate >/dev/null; then
	CAFFEINATED=1 exec caffeinate -i "$0" "$@"
fi

name=${1:-}
base=""   # общее для обоих прогонов
fault=""  # только в прогоне с неисправностью
lock=""
case "$name" in
	slow-read) fault="FAULT_DB_READ_DELAY_MS=100" ;;
	slow-transfer) fault="FAULT_DB_TRANSFER_DELAY_MS=200" ;;
	app-delay) fault="FAULT_APP_DELAY_MS=100" ;;
	small-pool) base="FAULT_DB_TRANSFER_DELAY_MS=200"; fault="DB_POOL_SIZE=2" ;;
	lock) lock=yes ;;
	errors) fault="FAULT_RATE=0.05" ;;
	cpu) fault="FAULT_APP_CPU_MS=50" ;;
	memory) fault="FAULT_APP_MEMORY_MB=256" ;;
	*) echo "имя: slow-read | slow-transfer | app-delay | small-pool | lock | errors | cpu | memory" >&2; exit 2 ;;
esac

cd "$(dirname "$0")/.." || exit 1
RPS=${RPS:-50}
WARMUP=${WARMUP:-45}
DURATION=${DURATION:-90}
out=gatling/target/experiments/$(date +%Y%m%d-%H%M%S)-$name
mkdir -p "$out"

clear_faults() {
	unset FAULT_RATE FAULT_DB_READ_DELAY_MS FAULT_DB_TRANSFER_DELAY_MS FAULT_APP_DELAY_MS \
		FAULT_APP_CPU_MS FAULT_APP_MEMORY_MB DB_POOL_SIZE
}

# Трассировка остаётся такой же, как до запуска
TRACING=$(docker compose exec -T app printenv OTEL_JAVAAGENT_ENABLED 2>/dev/null || echo "${TRACING:-false}")
export TRACING

restart_app() {
	docker compose up -d --wait --no-deps --force-recreate app >"$out/compose.log" 2>&1
}

lock_pid=""
restore() {
	trap '' INT TERM HUP
	echo "восстанавливаю настройки из .env"
	if [ -n "$lock_pid" ]; then kill "$lock_pid" 2>/dev/null; fi
	docker compose exec -T postgres sh -c 'psql -q -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atc "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE application_name = '\''lab-lock'\''"' >/dev/null 2>&1
	clear_faults
	if restart_app && ./db/reset-data.sh >/dev/null; then
		echo "настройки восстановлены, данные сброшены"
	else
		echo "НЕ УДАЛОСЬ восстановить, см. $out/compose.log" >&2
	fi
}
trap restore EXIT
trap 'exit 130' INT TERM HUP

load() { # load <длительность> <лог>
	./mvnw -B -f gatling/pom.xml gatling:test -Dgatling.simulationClass=banking.MixedSimulation \
		-Drps="$RPS" -DrampSeconds=10 -DdurationSeconds="$1" -DmaxFailedPercent=100 >"$2" 2>&1
}

phase() { # phase <control|fault>
	clear_faults
	export FAULT_RATE=0
	for pair in $base; do export "$pair"; done
	if [ "$1" = fault ]; then
		for pair in $fault; do export "$pair"; done
	fi
	restart_app || { echo "приложение не запустилось, см. $out/compose.log" >&2; exit 1; }
	./db/reset-data.sh >/dev/null || exit 1
	echo "$1: прогрев ${WARMUP}s"
	load "$WARMUP" "$out/$1-warmup.log"
	./db/reset-data.sh >/dev/null || exit 1
	sleep 10
	start=$(date +%s)
	echo "$1: замер ${DURATION}s"
	if [ "$1" = fault ] && [ -n "$lock" ]; then
		(sleep 30; ./faults/lock-rows.sh 20 1000 >"$out/lock.log" 2>&1) &
		lock_pid=$!
	fi
	load "$DURATION" "$out/$1.log" || { echo "Gatling не запустился, см. $out/$1.log" >&2; exit 1; }
	end=$(date +%s)
	if [ -n "$lock_pid" ]; then wait "$lock_pid"; lock_pid=""; fi
	echo "$start $end" >"$out/$1-window.txt"
	./db/reset-data.sh --verify-only >"$out/$1-verify.log" 2>&1 && echo "$1: инварианты выполняются" || echo "$1: ИНВАРИАНТЫ НАРУШЕНЫ"
}

phase control
phase fault

echo
echo "эксперимент: $name; изменено: ${fault:-блокировка 1000 счетов на 20 с}${base:+; в обоих прогонах: $base}"
for p in control fault; do
	read -r start end <"$out/$p-window.txt"
	echo "== $p ($(date -r "$start" +%T)–$(date -r "$end" +%T))"
	grep -E '> (request count|response time (50th|95th|99th))' "$out/$p.log" | tr -s ' '
	echo "http://localhost:3000/d/red?from=${start}000&to=${end}000"
done
echo "результаты: $out"
