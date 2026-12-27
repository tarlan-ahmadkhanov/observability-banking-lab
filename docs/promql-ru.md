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
