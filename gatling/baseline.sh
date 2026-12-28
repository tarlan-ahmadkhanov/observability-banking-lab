#!/bin/sh
# Серия одинаковых прогонов для baseline: прогрев, затем RUNS прогонов со сбросом данных перед каждым.
# ВНИМАНИЕ: удаляет все счета, платежи и транзакции лаборатории.
# Параметры задаются переменными окружения, например: RPS=100 RUNS=3 ./gatling/baseline.sh
set -eu

# Не даём ноутбуку заснуть во время серии
if [ -z "${CAFFEINATED:-}" ] && command -v caffeinate >/dev/null; then
	CAFFEINATED=1 exec caffeinate -i "$0" "$@"
fi

RUNS=${RUNS:-3}
RPS=${RPS:-50}
RAMP=${RAMP:-30}
DURATION=${DURATION:-300}
WARMUP=${WARMUP:-120}
SIMULATION=${SIMULATION:-banking.MixedSimulation}

cd "$(dirname "$0")/.."
# Baseline всегда без искусственных неисправностей, даже если они включены в .env
export FAULT_RATE=0 FAULT_DB_READ_DELAY_MS=0 FAULT_DB_TRANSFER_DELAY_MS=0 FAULT_APP_DELAY_MS=0 FAULT_APP_CPU_MS=0 FAULT_APP_MEMORY_MB=0
out=gatling/target/baseline/$(date +%Y%m%d-%H%M%S)
mkdir -p "$out"

load() { # load <длительность> <файл лога>
	./mvnw -B -f gatling/pom.xml gatling:test -Dgatling.simulationClass="$SIMULATION" \
		-Drps="$RPS" -DrampSeconds="$RAMP" -DdurationSeconds="$1" >"$2" 2>&1
}

conditions() {
	date
	echo "simulation=$SIMULATION rps=$RPS rampSeconds=$RAMP durationSeconds=$DURATION warmupSeconds=$WARMUP runs=$RUNS"
	sysctl -n machdep.cpu.brand_string hw.ncpu hw.memsize 2>/dev/null || true
	pmset -g batt 2>/dev/null | head -2 || true
	uptime
	docker version --format 'docker {{.Server.Version}}'
	docker info --format 'docker VM: cpus={{.NCPU}} mem={{.MemTotal}}'
	echo "containers:"
	docker ps --format '  {{.Names}} {{.Image}}'
	echo "git: $(git rev-parse --short HEAD 2>/dev/null) $(git status --porcelain 2>/dev/null | wc -l | tr -d ' ') uncommitted"
}

sampler=
stop_sampler() {
	if [ -n "$sampler" ]; then
		kill "$sampler" 2>/dev/null || true
		wait "$sampler" 2>/dev/null || true
		sampler=
	fi
}
trap stop_sampler EXIT

conditions >"$out/conditions.txt"

# Свежий JVM, затем одинаковый прогрев
docker compose restart app >/dev/null
docker compose up -d --wait >/dev/null
./db/reset-data.sh >/dev/null
echo "warmup ${WARMUP}s"
load "$WARMUP" "$out/warmup.log" || echo "прогрев завершился с ошибками, см. $out/warmup.log"

run=1
while [ "$run" -le "$RUNS" ]; do
	./db/reset-data.sh >/dev/null
	sleep 30
	(
		while :; do
			docker stats --no-stream --format '{{.Name}};{{.CPUPerc}};{{.MemUsage}}' \
				$(docker ps --filter name=observability-banking-lab- --format '{{.Names}}')
			sleep 3
		done
	) >"$out/run-$run-stats.csv" &
	sampler=$!
	echo "run $run/$RUNS"
	uptime >"$out/run-$run-host.txt"
	result=ok
	load "$DURATION" "$out/run-$run.log" || result=FAILED
	uptime >>"$out/run-$run-host.txt"
	stop_sampler
	if ./db/reset-data.sh --verify-only >"$out/run-$run-verify.log" 2>&1; then
		echo "run $run: gatling=$result invariants=ok"
	else
		echo "run $run: gatling=$result invariants=FAILED"
	fi
	run=$((run + 1))
done

./db/reset-data.sh >/dev/null
echo "results: $out"
