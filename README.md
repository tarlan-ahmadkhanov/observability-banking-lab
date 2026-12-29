# Observability Banking Lab

Локальная лаборатория для практики Observability и Performance Engineering: небольшой банковский backend (модульный монолит), PostgreSQL и нагрузка из Gatling.

**Статус:** приложение, нагрузка, метрики, логи, трассы и эксперименты с неисправностями работают. Что сделано и чего нет — в [описании проекта](docs/overview-ru.md).

## Документы

- **[Описание проекта](docs/overview-ru.md)** — задачи, стек, принятые решения
- **[Мануал: как учиться разбирать систему](docs/manual-ru.md)** — затем как на нём учиться
- **[Задачи для закрепления](docs/tasks-ru.md)** — от простого к сложному, с самопроверкой
- [Требования и архитектура](docs/observability-banking-lab-trebovaniya-i-arhitektura-ru.md)
- [План реализации и принятые решения](docs/plan-realizacii-ru.md)

## Стек

Java 21, Spring Boot 4.2.1, Maven, PostgreSQL, Docker Compose, Gatling.

## Запуск

Команды выполняются из корня репозитория. Нужен Docker; для разработки и тестов — ещё JDK 21.

```bash
cp .env.example .env                        # один раз, затем задайте пароль
docker compose up -d --build --wait         # база и приложение в контейнерах
curl http://localhost:8080/actuator/health  # состояние приложения и БД
docker compose logs -f app                  # логи приложения
docker compose down                         # остановить, данные сохраняются
```

Разработка без контейнера приложения (порт 8080 должен быть свободен):

```bash
docker compose stop app
docker compose up -d --wait postgres
./mvnw spring-boot:run   # приложение читает .env из каталога запуска
./mvnw test              # тесты поднимают свой PostgreSQL через Testcontainers
```

| Контейнер | Лимиты | Порт |
| --- | --- | --- |
| `app` | 2 CPU, 1 ГиБ, heap 512 МБ, G1 | `localhost:8080` (`APP_PORT`) |
| `postgres` | 2 CPU, 2 ГиБ | `localhost:5432` (`POSTGRES_PORT`) |

Консоль БД: `docker compose exec postgres psql -U banking -d banking`. `docker compose down -v` удаляет и том с данными. Учётные данные из `.env` применяются только при первой инициализации тома.

API для чтения (идентификаторы счетов в тестовых данных: 1–10000):

```bash
curl http://localhost:8080/api/v1/accounts/1001
curl http://localhost:8080/api/v1/accounts/1001/balance
curl "http://localhost:8080/api/v1/accounts/1001/transactions?page=0&size=20"   # size от 1 до 100
```

Платежи:

```bash
curl -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" -H "Idempotency-Key: $(uuidgen)" \
  -d '{"sourceAccountId":1001,"destinationAccountId":1002,"amount":100.00,"currency":"EUR"}'
curl http://localhost:8080/api/v1/payments/<paymentId>
```

Повтор с тем же `Idempotency-Key` и тем же телом возвращает прежний платёж с кодом `200` без списания, с другим телом — `422`. Ключ действует в пределах счёта отправителя.

Тестовые данные (10 000 счетов, 500 000 платежей, 1 000 000 транзакций):

```bash
./db/reset-data.sh   # УДАЛЯЕТ все данные лаборатории и создаёт их заново, около 20 секунд
docker compose exec -T postgres psql -U banking -d banking -v ON_ERROR_STOP=1 < db/verify.sql   # проверить инварианты
```

Перед `reset-data.sh` схема должна существовать: хотя бы раз запустите приложение. Запускайте сброс перед каждым нагрузочным прогоном.

## Метрики

```bash
curl http://localhost:8080/actuator/prometheus
curl -s http://localhost:8080/actuator/prometheus | grep -E '^(payments_total|hikaricp_connections)'
```

`payments_total{result=...}` — запросы на платёж по результату. Запросы, не прошедшие валидацию (400), в нём не учитываются: они видны в `http_server_requests_seconds_count`.

### Prometheus

Запускается только с profile `metrics`, интерфейс: http://localhost:9090 (состояние сбора — на странице Status → Target health).

```bash
docker compose --profile metrics up -d --build --wait
docker compose --profile metrics down
```

`down` без `--profile metrics` не остановит Prometheus. История метрик хранится 15 дней в томе `prometheus-data`. Примеры запросов — в [promql-ru.md](docs/promql-ru.md). 

### Grafana

Поднимается тем же profile `metrics`: http://localhost:3000. Дашборды в папке Lab открываются без входа только на чтение:

- [RED: запросы, ошибки, задержка](http://localhost:3000/d/red)
- [JVM](http://localhost:3000/d/jvm)
- [Пулы и платежи](http://localhost:3000/d/pools)
- [PostgreSQL](http://localhost:3000/d/postgres), [Контейнеры](http://localhost:3000/d/containers), [VM Docker](http://localhost:3000/d/vm) — данные появляются с profile `infra`

Data source и дашборды берутся из `observability/grafana/`; правки в интерфейсе не сохраняются. Для редактирования и Explore войдите как `admin`, пароль — `GRAFANA_ADMIN_PASSWORD` из `.env` (без него `admin`).

## Размер пула соединений

Задаётся переменной `DB_POOL_SIZE` (по умолчанию 10), например `DB_POOL_SIZE=2 docker compose up -d --wait app`. Результаты сравнения — в [experiment-pool-ru.md](docs/experiment-pool-ru.md).

## Логи

В контейнере приложение пишет JSON (формат ECS), при запуске через `mvnw` — обычный текст. У каждого запроса есть `requestId`: он берётся из заголовка `X-Request-ID` или создаётся, и возвращается в ответе.

```bash
curl -i -H 'X-Request-ID: my-test-1' http://localhost:8080/api/v1/accounts/1
docker compose logs app | grep my-test-1
```

Что пишется:

| Запись | Уровень | Поля |
| --- | --- | --- |
| Запрос обработан (кроме `/actuator/**`) | INFO | `method`, `route`, `status`, `durationMs` |
| Платёж выполнен / повторён | INFO | ID счетов, `paymentId` |
| Платёж отклонён / не выполнен | WARN | ID счетов, `reason` |
| Непредвиденная ошибка | ERROR | стек |
| Искусственная ошибка | WARN (4xx), ERROR (5xx) | `status` |

Суммы, балансы, тела запросов и `Idempotency-Key` не пишутся.

### Loki

Loki и Grafana поднимаются с profile `logs`; вместе с метриками — оба profile:

```bash
docker compose --profile metrics --profile logs up -d --build --wait
docker compose --profile metrics --profile logs down
curl http://localhost:3100/ready
```

Healthcheck у Loki нет (в образе нет shell и `curl`), поэтому `--wait` не ждёт его готовности: `/ready` отвечает `ready` примерно через 15 секунд после старта. Логи хранятся 7 дней в томе `loki-data`. 

Логи собирает Alloy (состояние: http://localhost:12345) — только контейнеры `app` и `postgres` этого проекта. Для этого ему смонтирован `/var/run/docker.sock`, что даёт полный доступ к Docker на машине: такая настройка годится только локально.

Искать — в Grafana, Explore (вход как `admin`), data source Loki:

```logql
{service="app"}
{service="app", level="ERROR"}
{service="app"} |= "my-test-1" | json
{service="postgres"}
```

Метки — `service` и `level` (Loki сам добавляет `service_name`); `requestId` и остальные поля достаются через `| json`. Дашборд [Логи](http://localhost:3000/d/logs); разбор запросов — в [logql-ru.md](docs/logql-ru.md).

## Трассировка

В образе есть OpenTelemetry Java Agent; по умолчанию он выключен. Collector и Tempo запускаются с profile `traces`:

```bash
TRACING=true docker compose --profile metrics --profile logs --profile traces up -d --build --wait
docker compose --profile metrics --profile logs --profile traces down
```

Постоянно включить — `TRACING=true` в `.env`; без этого следующий `up` выключит трассировку. Включайте её вместе с profile `traces`, иначе приложению некуда отправлять трассы.

Смотреть: [Grafana](http://localhost:3000), Explore → Tempo (вход как `admin`). Из записи лога в трассу и обратно можно перейти по ссылке; что где смотреть — в [signals-ru.md](docs/signals-ru.md), запросы TraceQL — в [traceql-ru.md](docs/traceql-ru.md).

- Collector отбрасывает трассы `/actuator/**` целиком и ждёт 5 секунд перед решением, поэтому трасса появляется в Tempo с задержкой.
- Трассы хранятся 7 дней в томе `tempo-data`.
- Tempo пишет в свой лог `error calling scheduler ... no jobs found`, когда ему нечего уплотнять.
- Чтобы печатать spans в лог приложения: `OTEL_TRACES_EXPORTER=console`.

## Метрики PostgreSQL

Сервис `postgres_exporter` запускается с profile `infra`. Перед первым запуском задайте в `.env` пароль `MONITORING_PASSWORD`.

```bash
TRACING=true docker compose --profile metrics --profile logs --profile traces --profile infra up -d --wait
curl -s -G http://localhost:9090/api/v1/query --data-urlencode 'query=pg_up'   # 1 — exporter видит базу
```

- Пользователя `monitoring` и расширение `pg_stat_statements` при каждом запуске настраивает одноразовый сервис [init.sql](observability/postgres-exporter/init.sql). У пользователя есть только роль `pg_monitor`: таблицы приложения он не читает.
- Время запросов: `pg_stat_statements_seconds_total` и `pg_stat_statements_calls_total`; текст запроса — в `pg_stat_statements_query_id` по метке `queryid`.
- `PG_PRELOAD=` (пустое значение) в `.env` выключает `pg_stat_statements` после пересоздания базы.
- Ожидания блокировок дольше 1 секунды PostgreSQL пишет в лог, он виден в Loki: `{service="postgres"} |= "still waiting"`.
- Предупреждение exporter про отсутствующий `postgres_exporter.yml` можно не учитывать.

## Метрики контейнеров и VM

cAdvisor (контейнеры) и Node Exporter (виртуальная машина Docker) тоже входят в profile `infra`. Это метрики VM Docker, а не самого ноутбука.

- Prometheus сохраняет только контейнеры этой лаборатории. Имя сервиса — в метке `container_label_com_docker_compose_service`.
- cAdvisor получает сокеты Docker и containerd, то есть фактически доступ ко всем контейнерам ноутбука.
- Корень VM в exporters не монтируется: через него видны общие папки macOS, а обход этих папок изнутри VM может зависнуть так, что поможет только перезапуск Docker Desktop.
- Node Exporter слушает `172.17.0.1:9100` (мост `docker0` внутри VM).

## Искусственные ошибки

Чтобы на дашбордах были ошибки, задайте в `.env` долю запросов и пересоздайте приложение:

```bash
# в .env: FAULT_RATE=0.025
docker compose up -d --build --wait app
```

Случайный успешный запрос к API получает 400, 409, 429, 500, 502, 503 или 504 с текстом «Искусственная ошибка лаборатории». Платёж при этом откатывается и учитывается в `payments_total{result="error"}`. `FAULT_RATE=0` выключает ошибки.

Нагрузку при включённых ошибках запускайте с `-DmaxFailedPercent=5`, иначе Gatling сочтёт прогон неуспешным. `baseline.sh` выключает ошибки сам.

## Искусственные задержки

Задаются в миллисекундах (0 — выключено, не больше 10000), каждая включается отдельно:

| Переменная | Что делает | Как выглядит в трассе |
| --- | --- | --- |
| `FAULT_DB_READ_DELAY_MS` | `pg_sleep` перед чтением счёта, истории и платежа | долгий span `SELECT pg_sleep(?)` |
| `FAULT_DB_TRANSFER_DELAY_MS` | `pg_sleep` в транзакции перевода, до блокировки счетов | то же |
| `FAULT_APP_DELAY_MS` | пауза в приложении до контроллера, без соединения с базой | время в начале запроса, не покрытое spans |

```bash
FAULT_APP_DELAY_MS=100 docker compose up -d --build --wait app   # включить
docker compose up -d --wait app                                  # вернуть значения из .env
```

## Нагрузка на CPU и память приложения

| Переменная | Что делает | Пределы |
| --- | --- | --- |
| `FAULT_APP_CPU_MS` | каждый запрос к API тратит столько миллисекунд процессорного времени до контроллера | до 1000 |
| `FAULT_APP_MEMORY_MB` | столько МиБ кучи занято всё время работы приложения | до 256, и куче должно оставаться 128 МиБ |

Включаются и выключаются так же, как задержки. CPU приложения ограничен двумя ядрами: 20 мс на запрос при 50 RPS — это примерно одно ядро, а 50 мс уже больше лимита.

## Эксперименты с неисправностями

```bash
./faults/experiment.sh slow-read      # и другие имена из таблицы
```

Скрипт делает контрольный прогон и прогон с неисправностью (по умолчанию 50 RPS, прогрев 45 с, замер 90 с), проверяет инварианты и возвращает настройки из `.env`, в том числе после Ctrl+C. **Удаляет все данные лаборатории** и перезапускает приложение. Занимает около 6 минут, крышку ноутбука не закрывайте.

| Имя | Изменённая переменная |
| --- | --- |
| `slow-read` | медленный SQL на чтении, 100 мс |
| `slow-transfer` | медленный SQL в переводе, 200 мс |
| `app-delay` | задержка приложения, 100 мс |
| `small-pool` | пул 2 соединения вместо 10 (в обоих прогонах перевод замедлен на 200 мс) |
| `lock` | на 30-й секунде на 20 с блокируются 1000 счетов (`faults/lock-rows.sh`) |
| `errors` | 5% искусственных ошибок |
| `cpu` | 50 мс CPU на запрос |
| `memory` | 256 МиБ занятой памяти |

Отчёты Gatling — в `gatling/target/gatling/`, окна замеров и ссылки на дашборды скрипт печатает в конце.

## Слепой разбор

```bash
./faults/blind.sh          # случайная неисправность под нагрузкой, 8 минут (MINUTES=…)
./faults/blind.sh answer   # что было включено
```

Найдите причину по дашбордам, логам и трассам, назовите факты, которые её подтверждают, и только потом открывайте ответ. Объявления о включённых неисправностях в этом режиме не пишутся в лог. **Удаляет все данные лаборатории.**

## Нагрузка (Gatling)

Нужны запущенные контейнеры и JDK 21. Перед прогоном сбросьте данные: `./db/reset-data.sh`.

```bash
./mvnw -f gatling/pom.xml gatling:test -Dgatling.simulationClass=banking.MixedSimulation \
  -Drps=50 -DrampSeconds=30 -DdurationSeconds=300
```

Сценарии: `banking.ReadSimulation` (только чтение), `banking.PaymentSimulation` (только переводы), `banking.MixedSimulation` (80/20).

| Параметр | По умолчанию | Значение |
| --- | --- | --- |
| `baseUrl` | `http://localhost:8080` | адрес приложения |
| `rps` | 50 | целевые запросы в секунду (открытая модель) |
| `rampSeconds` | 30 | разгон от 1 до `rps` |
| `durationSeconds` | 300 | длительность после разгона |
| `writeShare` | 0 / 100 / 20 по сценарию | доля переводов, % |
| `seed` | 1 | повторяет типы запросов, счета и суммы |

Отчёт: `gatling/target/gatling/<прогон>/index.html`. Любой неуспешный запрос проваливает прогон. Средний RPS в отчёте ниже `rps`, потому что включает разгон.
