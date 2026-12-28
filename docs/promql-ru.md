# PromQL на метриках лаборатории

Запросы выполняются на http://localhost:9090 (вкладка Query, для графиков — Graph). `uri!~"/actuator/.*"` убирает healthcheck и сбор метрик.

## Основные приёмы

**`rate`** — средняя скорость роста счётчика в секунду за окно. Для HTTP это RPS.

```promql
rate(http_server_requests_seconds_count{uri!~"/actuator/.*"}[1m])
```

**`sum by`** — складывает ряды и оставляет только перечисленные метки.

```promql
sum by (uri, method) (rate(http_server_requests_seconds_count{uri!~"/actuator/.*"}[1m]))
sum by (result) (rate(payments_total[1m]))
```

**Доля ошибок.** `or vector(0)` нужен, чтобы без ошибок получить 0, а не пустой ответ.

```promql
(sum(rate(http_server_requests_seconds_count{uri!~"/actuator/.*",status=~"4..|5.."}[1m])) or vector(0))
/
sum(rate(http_server_requests_seconds_count{uri!~"/actuator/.*"}[1m]))
```

**`histogram_quantile`** — перцентиль по интервалам гистограммы. Метка `le` — верхняя граница интервала, её обязательно оставить в `sum by`.

```promql
histogram_quantile(0.95, sum by (le) (rate(http_server_requests_seconds_bucket{uri!~"/actuator/.*"}[1m])))
histogram_quantile(0.95, sum by (le, uri) (rate(http_server_requests_seconds_bucket{uri!~"/actuator/.*"}[1m])))
```

**Gauge** берётся как есть, без `rate`:

```promql
hikaricp_connections_active
tomcat_threads_busy_threads
```

## Сверка с Gatling

Смешанный сценарий, 50 RPS: разгон 15 секунд, нагрузка 120 секунд (после прогрева на 20 RPS).

| Показатель | Gatling | Prometheus |
| --- | --- | --- |
| Всего запросов | 6 382 | 6 382 (разность счётчика до и после) |
| RPS на ровном участке | 50 (задано) | 50,0 (`rate`) |
| Доля ошибок | 0 | 0 |
| p50 | 4 мс | 1,6 мс |
| p95 | 10 мс | 7,3 мс |
| p99 | 12 мс | 9,4 мс |

## Почему цифры могут расходиться

- **`increase` — оценка, а не точный подсчёт.** Он растягивает рост между крайними точками на всё окно: в этом прогоне по сумме получилось около 6 600 вместо 6 382. Точное число даёт разность значений счётчика в два момента.
- **Gatling мерит время на клиенте, приложение — внутри себя.** Разница в задержках, вероятно, в основном от пути запроса через Docker; отдельно мы это не измеряли.
- **Перцентиль из гистограммы приближённый:** внутри интервала значения считаются распределёнными равномерно.
- **Средний RPS в отчёте Gatling (47,3)** включает разгон, поэтому он ниже заданных 50.
- **Новый временной ряд** (первый запрос с новым путём или статусом) `rate` и `increase` учитывают не полностью.

## Инфраструктура и база данных (этап 5)

Эти запросы использованы в дашбордах [PostgreSQL](http://localhost:3000/d/postgres), [Контейнеры](http://localhost:3000/d/containers) и [VM Docker](http://localhost:3000/d/vm). Нужны profile `metrics` и `infra`.

**Какие запросы занимают базу.** Счётчик времени даёт секунды работы на секунду реального времени; текст запроса лежит в отдельной метрике и подставляется по `queryid`:

```promql
topk(5, sum by (queryid) (rate(pg_stat_statements_seconds_total{datname="banking",user="banking"}[1m])))
  * on (queryid) group_left (query) max by (queryid, query) (pg_stat_statements_query_id)
```

Умножение на метрику, равную 1, не меняет значение, а `group_left (query)` добавляет к нему метку с текстом. Средняя длительность получается делением того же прироста на прирост `pg_stat_statements_calls_total`.

**Упирается ли контейнер в лимит CPU:**

```promql
sum by (container_label_com_docker_compose_service) (rate(container_cpu_cfs_throttled_periods_total[1m]))
  / sum by (container_label_com_docker_compose_service) (rate(container_cpu_cfs_periods_total[1m]))
```

Это доля периодов по 100 мс, в которых контейнер израсходовал квоту и был остановлен.

**Память до лимита:** `container_memory_working_set_bytes / container_spec_memory_limit_bytes`.

**Очередь на ресурс в VM:** `rate(node_pressure_cpu_waiting_seconds_total[1m])` — доля времени, когда хотя бы одна задача ждала CPU.

### Что учесть при чтении

- **`reset-data.sh` виден на дашборде PostgreSQL.** Он работает под пользователем приложения, и его вставки длятся секунды, поэтому в «Топ 5» после сброса данных первыми идут они, а не запросы API.
- **Соединения, блокировки и длина транзакций — снимки** раз в 5 секунд. Короткие всплески между ними не видны.
- **Средняя длительность не заменяет p95:** `pg_stat_statements` не хранит распределение.
