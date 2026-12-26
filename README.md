# Observability Banking Lab

Локальная лаборатория для практики Observability и Performance Engineering: небольшой банковский backend (модульный монолит), PostgreSQL и нагрузка из Gatling.

**Статус:** Этап 1, подготовка. Бизнес-функции ещё не реализованы.

## Документы

- [Требования и архитектура](docs/observability-banking-lab-trebovaniya-i-arhitektura-ru.md)
- [План реализации и принятые решения](docs/plan-realizacii-ru.md)

## Стек

Java 21, Spring Boot 4.2.1, Maven, PostgreSQL, Docker Compose, Gatling.

## Запуск

Нужны JDK 21 и Docker. Пока запускается только база данных; подключение приложения — шаг 2 плана.

```bash
cp .env.example .env          # один раз, затем задайте пароль
docker compose up -d --wait   # запустить PostgreSQL и дождаться healthy
docker compose ps             # состояние
docker compose exec postgres psql -U banking -d banking
docker compose down           # остановить, данные сохраняются
```

PostgreSQL доступен на `localhost:5432`. Если порт занят другим проектом, измените `POSTGRES_PORT` в `.env`. `docker compose down -v` удаляет и том с данными.

Учётные данные из `.env` применяются только при первой инициализации тома.
