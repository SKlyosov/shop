# Shop — микросервисное приложение

Учебный (OTUS) проект интернет-магазина, реализованный в виде набора микросервисов на
**Spring Boot 3.5.5 / Spring Cloud 2025.0.0 / Java 21** (сборка Gradle, многомодульный проект).

## Назначение

Проект демонстрирует основные паттерны микросервисной архитектуры:

- **Service discovery** — реестр сервисов на Netflix Eureka;
- **Externalized configuration** — Spring Cloud Config Server, читающий конфигурацию из git-репозитория;
- **API Gateway** — Spring Cloud Gateway (WebFlux) с Resilience4j (Circuit Breaker, Retry, Bulkhead, Rate Limiter);
- **Каталог товаров** (`product-api`) — CRUD-сервис с Feign-клиентом к внешнему сервису скидок;
- **Оркестрация заказа (Saga)** — событийный сценарий поверх Kafka + transactional outbox и event sourcing;
- **Наблюдаемость** — трассировка (OpenTelemetry → Jaeger), метрики (Prometheus → Grafana), логи (Fluent Bit → Elasticsearch → Kibana).

## Компоненты

| Сервис / инфраструктура | Назначение | Порт (host) |
|---|---|---|
| `eureka-server` | Service discovery | 8761 |
| `config-server` | Config Server (git-backed) | 8888 |
| `gateway-api` | API Gateway (WebFlux) | 8080 |
| `product-api` | Каталог товаров (CRUD) | 8081 |
| `order-api` | Заказы: event sourcing + outbox | 8082 |
| `order-orchestrator` | Оркестратор Saga заказа | 8083 |
| `inventory-api` | Резервирование товара | 8084 |
| `payment-api` | Оплата заказа | 8085 |
| `postgres` | БД сервисов (`shopdb`) | 5432 |
| `mongodb` | Хранилище событий заказа (`order-events`) | 27017 |
| `kafka` / `zookeeper` | Брокер сообщений | 29092 (host) |
| `elasticsearch` / `kibana` | Логи | 9200 / 5601 |
| `prometheus` / `grafana` | Метрики | 9090 / 3000 |
| `jaeger` / `otel-collector` | Трассировка | 16686 / 4318 |

Внутри контейнера все прикладные сервисы слушают порт `8080` (host-порты проброшены как `8081–8085`).

## Сценарий обработки заказа (Saga)

1. `order-api` публикует событие заказа в топик заказов (event sourcing + outbox-релей).
2. `order-orchestrator` получает `OrderConfirmRequestedEvent`, создаёт Saga в состоянии `WAIT_PAYMENT` и отправляет `PaymentAuthorizeCommand` в `payment-api`.
3. `payment-api` подтверждает оплату (`PaymentAuthorizedEvent`) → оркестратор переходит в `WAIT_STOCK` и отправляет `ReserveStockCommand` в `inventory-api`.
4. `inventory-api` резервирует товар (`StockReservedEvent`) → оркестратор завершает Saga (`COMPLETED`) и публикует `OrderStatusChanged = CONFIRMED`.
5. При отказе оплаты или нехватке товара выполняется компенсация: `PaymentCancelCommand`, состояние `ROLLINGBACK`/`ROLLED_BACK`, статус заказа `CANCELLED`.

Каждый сервис обращается к своей части единой PostgreSQL; имена Kafka-топиков и прочие настройки задаются внешней конфигурацией (см. ниже).

## Порядок конфигурации при развёртывании

### 1. Требования

- **JDK 21** (Gradle toolchain требует именно 21; автозагрузка toolchain не настроена — JDK должен быть установлен локально);
- **Docker** + **Docker Compose**;
- Gradle устанавливать не нужно — используется обёртка `gradlew` (`gradlew.bat`).

### 2. Внешний репозиторий конфигурации

`config-server` клонирует git-репозиторий, указанный в `spring.cloud.config.server.git.uri`:

```yaml
SPRING_CLOUD_CONFIG_SERVER_GIT_URI: "https://github.com/<владелец>/config-properties"
SPRING_CLOUD_CONFIG_SERVER_GIT_DEFAULT_LABEL: "main"
SPRING_CLOUD_CONFIG_SERVER_GIT_SEARCH_PATHS: "{application}"
```

- Замените URI на свой репозиторий (в `docker-compose.yml` и `config-server/.../application-local.yml` он заполнен плейсхолдером).
- Внутри репозитория конфигурация лежит в папке, названной по имени приложения: `gateway-api/`, `product-api/`, `order-api/` и т.д.
- Именно там задаются: `spring.datasource.*`, имена Kafka-топиков (`topics.orders.*`, `topics.payment.*`, `topics.inventory.*`), адрес Feign-клиента скидок, маршруты и параметры Resilience4j у `gateway-api`.

Все сервисы-клиенты запускаются с `SPRING_CLOUD_CONFIG_FAIL_FAST=true` и ретраями, поэтому без доступного config-репозитория они не стартуют.

### 3. Сборка образов

Один `Dockerfile` собирает образ любого сервиса через build-arg `MODULE`:

```
./gradlew :${MODULE}:bootJar -x test
```

Сборка всего стека:

```bash
docker compose build          # или docker compose up --build
```

### 4. Запуск и порядок старта

```bash
docker compose up -d
```

Порядок старта обеспечивается `depends_on` и healthcheck'ами в `docker-compose.yml`:

1. `eureka-server` поднимается первым;
2. `config-server` стартует после того, как Eureka ответит на `/actuator/health` (контейнер `*-hc`);
3. `gateway-api` стартует после готовности Eureka и Config Server; `product-api`, `order-api`, `order-orchestrator`, `inventory-api`, `payment-api` — после готовности `postgres` и старта `kafka`/`mongodb`;
4. параллельно поднимается инфраструктура: `postgres`, `mongodb`, `kafka`/`zookeeper`, `otel-collector`/`jaeger`, `prometheus`/`grafana`, `elasticsearch`/`fluent-bit`/`kibana`.

### 5. Проверка работоспособности

- Реестр сервисов: http://localhost:8761
- Каталог товаров через шлюз: http://localhost:8080/product/api/v1/products
- Healthcheck: `http://localhost:8081/actuator/health` (аналогично для других сервисов)
- Метрики: http://localhost:8081/actuator/prometheus → Grafana http://localhost:3000 (admin/admin)
- Трассировка: http://localhost:16686 (Jaeger UI)
- Логи: http://localhost:5601 (Kibana)

### 6. Локальный запуск (без Docker)

Для `eureka-server`, `config-server` и `gateway-api` предусмотрен профиль `local` (`application-local.yml`), где Eureka — на `localhost:8761`, а маршруты шлюза заданы статически:

```bash
./gradlew :eureka-server:bootRun --args='--spring.profiles.active=local'
./gradlew :config-server:bootRun  --args='--spring.profiles.active=local'
./gradlew :gateway-api:bootRun    --args='--spring.profiles.active=local'
```

`product-api` не имеет `application-local.yml` — при локальном запуске ему требуются Config Server, база данных и сервис скидок (или WireMock в тестах).

## Текущее состояние проекта

Полностью реализованы и собираются **четыре** сервиса: `eureka-server`, `config-server`, `gateway-api`, `product-api`.
Сервисы `order-api`, `order-orchestrator`, `inventory-api`, `payment-api` на данный момент — скелеты: исходный код есть, но отсутствуют `build.gradle`, главный `@SpringBootApplication`-класс и `application.yml`, поэтому `docker compose up --build` для них пока не соберёт образы.

## Тестирование

```bash
./gradlew :product-api:test
./gradlew :product-api:test --tests "ru.innotech.productapi.adapters.controller.ProductControllerTest"
```

Интеграционные тесты `product-api` используют Testcontainers (PostgreSQL) и WireMock для заглушки внешнего сервиса скидок, поэтому требуют запущенного Docker-демона.

## Настройка AI-агента (OpenCode)

Репозиторий настроен для работы с AI-агентом [OpenCode](https://opencode.ai): его конфигурация и вспомогательные файлы лежат в каталоге `.opencode/` в корне репозитория, а сводные правила для агента — в `AGENTS.md`; и то и другое OpenCode подхватывает автоматически. В конфигурации агентом по умолчанию установлен встроенный агент **`plan`** (`"default_agent": "plan"`): каждая новая сессия стартует в режиме планирования.

### Файлы OpenCode в репозитории

```
.opencode/
├── opencode.jsonc                    # главный конфиг OpenCode
├── rules/                            # правила, включаемые в контекст каждой сессии
│   ├── constructor-injection.md
│   ├── git-new-files.md
│   ├── no-inner-classes.md
│   └── tdd.md
├── plugins/
│   └── shop-guards/
│       └── index.ts                  # локальный плагин: хуки на правку файлов
└── skills/                           # навыки, подгружаемые по типу задачи
    ├── fix-issue/
    │   ├── SKILL.md
    │   └── references/fix-checklist.md
    ├── review-pr/
    │   ├── SKILL.md
    │   └── references/review-checklist.md
    └── write-test/
        ├── SKILL.md
        └── references/examples.md
```

#### `.opencode/opencode.jsonc` — главный конфиг

Формат JSONC (JSON с комментариями). Ключи:

- `"default_agent": "plan"` — сессии стартуют в режиме планирования (обоснование — в подсекции «Обоснование» ниже);
- `"instructions": [".opencode/rules/*.md"]` — все правила из `.opencode/rules/` автоматически включаются в контекст каждой сессии;
- `"plugins": ["opencode-self-improvement"]` — внешний плагин сохранения контекста между сессиями: накапливает знания о проекте (решения, соглашения, команды сборки/тестов) и подмешивает их в последующие сессии; данные хранит вне репозитория, в каталоге пользователя;
- `"mcp"` — локальный MCP-сервер `playwright` (запускается через `npx -y @playwright/mcp@latest`): браузерная автоматизация — открытие страниц, клики, заполнение форм, скриншоты, консоль и сетевые логи; используется, в частности, для e2e-проверок;
- `"permissions"` — матрица разрешений на действия агента:

  | Действие | Шаблон ресурса | Эффект |
  |---|---|---|
  | `shell` | `*gradlew* *test*`, `*gradlew* *spotless*`, `*gradlew* *check*` | разрешено без запроса |
  | `shell` | `git branch *`, `git commit *`, `git push *` | только по явному подтверждению пользователя |
  | `shell` | `rm -rf *`, `rm -fr *` | запрещено |
  | `read` | `*` | разрешено |
  | `read` | `.env`, `.env.*` | запрещено (секреты); `.env.example` — разрешён |
  | `edit` | `*` | разрешено (защищённые файлы дополнительно блокирует плагин `shop-guards`, см. «Хуки» ниже) |
  | `external_directory` | `*` | запрещено — работа только внутри репозитория |

#### `.opencode/rules/*.md` — правила инженерных практик

Подключаются через `instructions` и обязательны в каждой сессии:

- `constructor-injection.md` — зависимости только через конструктор (`private final`, Lombok `@RequiredArgsConstructor`); field/setter-инъекция в production-коде запрещена (единственное исключение — `AbstractIntegrationTest`);
- `git-new-files.md` — новый файл сразу ставится в индекс (`git add`), пользователю предлагается коммит по Conventional Commits; `git commit` без явного подтверждения запрещён;
- `no-inner-classes.md` — один top-level класс на файл; DTO, исключения и хелперы — отдельные типы в своих пакетах (`adapters/**.dto`, `core/exception`, `core/model`);
- `tdd.md` — сначала падающий тест (red → green → refactor); новая или изменённая бизнес-логика без теста считается незавершённой.

#### `.opencode/plugins/shop-guards/index.ts` — локальный плагин

Загружается OpenCode автоматически из `.opencode/plugins/`; регистрирует два хука: блокировку правок защищённых файлов до выполнения и отложенный запуск Spotless/Checkstyle после правок `.java`-файлов. Подробное описание — в подсекции «Хуки» ниже.

#### `.opencode/skills/` — навыки

Каждый навык — каталог с `SKILL.md` (frontmatter: имя и условие загрузки) и справочниками в `references/`; OpenCode подгружает навык, когда задача совпадает с его описанием:

- `fix-issue` — диагностика и исправление дефектов по практикам проекта: воспроизведение падающим тестом (TDD), поиск первопричины, фикс с соблюдением соглашений (слои core/adapters, MDC-логирование, метрики ошибок), проверка модульными тестами + Spotless/Checkstyle, коммит `fix:`. Справочник `references/fix-checklist.md` — чеклист багфикса и идиомы кода из `product-api`;
- `review-pr` — ревью PR/диффа как единственная линия контроля (CI в проекте нет): защита от ломающих изменений (скелет-модули, версии, секреты, рассинхрон Kafka-DTO, «опечатка» `discout-api`), идиомы кода, покрытие тестами, локальная верификация. Справочник `references/review-checklist.md`;
- `write-test` — каноны написания тестов: интеграционные на `AbstractIntegrationTest` (Testcontainers PostgreSQL 12.3 + WireMock), unit-тесты на Mockito, фикстуры в `*TestUtil`-классах. Справочник `references/examples.md`.

#### `AGENTS.md` — свод правил для агента

Ориентационный документ в корне репозитория: сборка и toolchain (JDK 21, Gradle wrapper), структура модулей (четыре сборляемых сервиса + четыре намеренных скелета), команды, соглашения по коду, особенности тестирования, архитектурные заметки и явные запреты для агента (не трогать скелет-модули, не «чинить» опечатку `discout-api`, не править дублирующиеся Kafka-DTO в одном модуле, не поднимать версии). Загружается OpenCode автоматически при старте сессии в каждом репозитории.

### Обоснование

Агент `plan` исследует кодовую базу и формирует план работ, не редактируя файлы проекта; правки выполняются только после явного согласования плана и переключения в режим `build`. Такой порядок исключает ломающие изменения на стадии планирования, что для этого репозитория критично:

- модули `order-api`, `order-orchestrator`, `inventory-api`, `payment-api` — намеренные скелеты без `build.gradle` и `@SpringBootApplication`: любые «улучшающие» правки в них или попытка сделать корневой `./gradlew build` зелёным ломают сборку;
- Kafka-DTO в `core/model/shared/` дублируются дословно во всех модулях саги (общей библиотеки нет) — рассинхрон копий не виден на компиляции и проявляется только в рантайме, поэтому такие изменения требуют предварительного плана сразу на все модули;
- «очевидные» исправления вроде опечатки `discout-api` в Feign-клиенте ломают согласованное с ней тестовое свойство;
- версии Java/Spring Boot/Spring Cloud/Gradle зафиксированы, а runtime-конфигурация живёт во внешнем git-репозитории — «наведение порядка» здесь по определению является ломающим изменением.

Таким образом, планирование по умолчанию гарантирует, что перед любой правкой ограничения репозитория (см. `AGENTS.md`) учтены, а объём изменений согласован с пользователем.

### Хуки (`.opencode/plugins/shop-guards/`)

Локальный плагин OpenCode (загружается автоматически из `.opencode/plugins/`) регистрирует два хука на инструменты правки файлов (`edit`/`write`):

1. **Линтер и форматтер после правок кода.** После правки или создания `.java`-файла плагин запускает `gradlew spotlessApply` (форматтер), а если файл лежит в модуле с собственным `build.gradle` — ещё и `:<модуль>:checkstyleMain` (линтер; для скелетных модулей без `build.gradle` выполняется только Spotless, т.к. их checkstyle-задачи не компилируются). Запуск отложенный: Gradle стартует через ~1,5 с после последней правки в серии (антидребезг), выполнения сериализованы; вывод пишется в лог сервера OpenCode. Так правило «форматирование принадлежит Spotless — после правок выполнять `spotlessApply`» исполняется автоматически, без ручных прогонов.

2. **Блокировка защищённых файлов перед записью.** Хук `execute.before` до выполнения правки проверяет путь и отклоняет её с ошибкой (модель видит отказ и учитывает его), если файл:
   - `.env` / `.env.*` (кроме `.env.example`) — секреты;
   - внутри `.git/` — состояние репозитория меняется только git-командами;
   - lock-файл (`*.lock`, `*.lockfile`, `gradle.lockfile`, `package-lock.json`, `yarn.lock`, `pnpm-lock.yaml`, `Cargo.lock`, `poetry.lock` и т.п.) — генерируется менеджерами зависимостей и правится вручную не должен.
