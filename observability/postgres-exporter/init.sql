-- Пользователь мониторинга и pg_stat_statements. Скрипт можно запускать повторно.
\set ON_ERROR_STOP on
\getenv monitoring_password MONITORING_PASSWORD

-- Чтобы пароль из ALTER ROLE не остался в статистике запросов
SET pg_stat_statements.track_utility = off;

SELECT 'CREATE ROLE monitoring LOGIN'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'monitoring') \gexec
ALTER ROLE monitoring PASSWORD :'monitoring_password';
-- Только чтение статистики, без доступа к таблицам приложения
GRANT pg_monitor TO monitoring;

-- Расширение в отдельной схеме: public остаётся за миграциями Flyway
CREATE SCHEMA IF NOT EXISTS monitoring;
CREATE EXTENSION IF NOT EXISTS pg_stat_statements SCHEMA monitoring;
GRANT USAGE ON SCHEMA monitoring TO monitoring;
ALTER ROLE monitoring SET search_path = monitoring, public;
