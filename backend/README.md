# Backend

Java 21, Spring Boot, PostgreSQL, jOOQ и Liquibase

## Запуск в Docker

Из корня проекта:

```bash
docker compose up -d --build db backend
```

Бэкенд: http://localhost:8080
Запуск всего приложения описан в [главном README](../README.md)

Логи бэкенда:

```bash
docker compose logs -f backend
```

## Локальная разработка

Нужны Java 21 и Maven
Из корня проекта:

```bash
docker compose stop frontend backend
docker compose up -d db
cd backend
mvn spring-boot:run
```

При стандартных настройках БД приложение подключится автоматически
Если менял настройки, задай `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME` и `DB_PASSWORD`
в окружении запуска
Maven не читает `.env` автоматически

## Консольные инструменты

`AdminCreator` и `Benchmark` находятся в пакете `com.team.task_manager.tool`
Они запускаются отдельно, без Spring-контекста

Из папки `backend` собери классы и список зависимостей:

```bash
mvn compile dependency:build-classpath -Dmdep.outputFile=target/classpath.txt
```

Для сборки нужны запущенная PostgreSQL и переменные `DB_HOST`, `DB_PORT`,
`DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`: Maven применяет миграции и генерирует jOOQ

### Создание администратора

Задай `ADMIN_USERNAME` и `ADMIN_PASSWORD` в окружении запуска
Пароль должен содержать от 8 до 32 символов, как при обычной регистрации
Утилита использует `DB_*`; значения по умолчанию совпадают с настройками приложения
Схема БД должна быть подготовлена миграциями

```bash
java -cp "target/classes:$(cat target/classpath.txt)" com.team.task_manager.tool.AdminCreator
```

Будет создан новый пользователь с ролью `ADMIN` и BCrypt-хешем пароля
Если логин занят, утилита завершится с кодом `1`, не меняя существующий аккаунт
После создания можно войти через обычную форму входа и убрать `ADMIN_PASSWORD` из окружения
Утилита не читает `.env` и не выполняется при запуске бэкенда

Для запуска в Docker задай `ADMIN_USERNAME` и `ADMIN_PASSWORD` в корневом `.env`
Docker Compose передаст их в контейнер бэкенда
После изменения `.env` пересоздай контейнер и дождись готовности бэкенда:

```bash
docker compose up -d --build --wait backend
```

Затем из корня проекта вручную запусти создание администратора:

```bash
docker compose exec backend sh -ec 'mvn --batch-mode --no-transfer-progress dependency:build-classpath -Dmdep.outputFile=target/classpath.txt && exec java -cp "target/classes:$(cat target/classpath.txt)" com.team.task_manager.tool.AdminCreator'
```

### Замеры алгоритмов

```bash
java -cp "target/classes:$(cat target/classpath.txt)" com.team.task_manager.tool.Benchmark
```

Самому бенчмарку подключение к БД не требуется

## Импорт задач

`POST /tasks/import` принимает CSV или JSON в multipart-поле `file`
Все пять полей обязательны по наличию: `name`, `description`, `priority`, `deadline`,
`estimatedDurationMinutes`. Описание, дедлайн и длительность допускают `null` в JSON
или пустую ячейку в CSV; отсутствие поля или колонки отклоняется
Формат выбирается по расширению файла через `TaskImportType`
Разбор выполняют отдельные реализации `TaskImporter` в `service/task/importer`

Ограничения полей для обоих форматов заданы в
[`tasks.xsd`](src/main/resources/import/tasks.xsd)
Задачи проверяются через XML-представление в памяти, XML-файл загружать не нужно
При ошибке возвращается `400`. Ошибки ограничений XSD содержат поле и строку CSV
либо индекс JSON; ошибки структуры JSON возвращаются общим сообщением
Все задачи и владельцы сохраняются одной транзакцией; при ошибке не сохраняется ничего

### Импорт для нескольких пользователей

Администратор использует `POST /admin/tasks/import`, файл передаётся в multipart-поле `file`
Помимо пяти полей задачи каждая запись JSON должна содержать `ownerUserId`,
а CSV — одноимённую колонку. Это положительный целочисленный ID существующего пользователя
Найти ID можно через `GET /users/search?query=...` или `GET /admin/users`

```csv
ownerUserId,name,description,priority,deadline,estimatedDurationMinutes
12,Подготовить отчёт,,5,,60
25,Проверить расчёты,,8,,30
```

Каждый указанный пользователь становится автором и владельцем своей задачи; статус — `planned`
При успехе возвращается `201` без тела. Ошибки файла или владельца возвращаются с кодом `400`
и указанием записи. При ошибке любой записи или сохранения откатывается весь файл,
включая задачи других владельцев
Обычный `/tasks/import` не позволяет выбирать владельца и создаёт задачи только текущему пользователю

## Тесты и форматирование

Из папки `backend`
Для тестов нужна запущенная БД

```bash
mvn test
mvn spotless:check checkstyle:check
```

Применить форматирование:

```bash
mvn spotless:apply
```

[Описание API](../docs/openapi.yaml)
