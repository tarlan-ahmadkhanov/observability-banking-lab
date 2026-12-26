# Observability Banking Lab

Локальная лаборатория для практики Observability и Performance Engineering: небольшой банковский backend (модульный монолит), PostgreSQL и нагрузка из Gatling.

**Статус:** Этап 1, подготовка. Бизнес-функции ещё не реализованы.

## Документы

- [Требования и архитектура](docs/observability-banking-lab-trebovaniya-i-arhitektura-ru.md)
- [План реализации и принятые решения](docs/plan-realizacii-ru.md)

## Стек

Java 21, Spring Boot 4.2.1, Maven, PostgreSQL, Docker Compose, Gatling.

## Запуск

Нужны JDK 21 и Docker. Команды выполняются из корня репозитория: приложение читает `.env` из каталога запуска.

```bash
./mvnw spring-boot:run                       # приложение на порту 8080, нужна запущенная БД
curl http://localhost:8080/actuator/health   # состояние приложения и БД
./mvnw test                                  # тесты, поднимают свой PostgreSQL через Testcontainers
```

База данных:

```bash
cp .env.example .env          # один раз, затем задайте пароль
docker compose up -d --wait   # запустить PostgreSQL и дождаться healthy
docker compose ps             # состояние
docker compose exec postgres psql -U banking -d banking
docker compose down           # остановить, данные сохраняются
```

PostgreSQL доступен на `localhost:5432`. Если порт занят другим проектом, измените `POSTGRES_PORT` в `.env`. `docker compose down -v` удаляет и том с данными.

Учётные данные из `.env` применяются только при первой инициализации тома.
