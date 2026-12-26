# Observability Banking Lab

Локальная лаборатория для практики Observability и Performance Engineering: небольшой банковский backend (модульный монолит), PostgreSQL и нагрузка из Gatling.

**Статус:** Этап 1. Работают чтение и идемпотентные платежи. Приложение и база запускаются в Docker Compose. Далее — нагрузка.

## Документы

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
