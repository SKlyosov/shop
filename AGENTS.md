# AGENTS.md

Spring Boot 3.5.5 / Spring Cloud 2025.0.0 microservices monorepo (Gradle multi-project). OTUS course project "shop": an e-commerce backend — service discovery (Eureka), externalized config (Config Server), WebFlux API gateway, product catalog CRUD (`product-api`), and a Kafka-based order saga (partially implemented). There is no CI; this file and README.md are the only orientation docs — README.md carries the full architecture and deployment story.

## Build & toolchain

- Gradle wrapper 8.14.3. Use `./gradlew` (or `gradlew.bat` on Windows). No CI exists.
- Java 21 via Gradle toolchain (`build.gradle` → `languageVersion = 21`). Toolchain auto-download is NOT configured, so a local JDK 21 must be installed or every compile/test task fails with `Cannot find a Java installation ...`. The reference dev machine uses Microsoft OpenJDK 21 (`%LOCALAPPDATA%\Programs\Microsoft\jdk-21.0.10.7-hotspot`).
- Root `build.gradle` applies `java`, Spring Boot, Checkstyle and Spotless to ALL subprojects, sets `jar.enabled=false` (only `bootJar`), and forces `spring.profiles.active=test` on every `Test` task.

## Commands

- Setup: install JDK 21; a running Docker daemon is required for integration tests (Testcontainers).
- Build one service: `./gradlew :<module>:bootJar` (the `Dockerfile` uses `./gradlew :${MODULE}:bootJar -x test`)
- Quick compile check: `./gradlew :<module>:compileJava`
- Run the full stack: `docker compose up --build`
- Run a service locally (profile `local`; works for `eureka-server`, `config-server`, `gateway-api`):
  `./gradlew :gateway-api:bootRun --args='--spring.profiles.active=local'`
- Tests (only `product-api` has tests; they need Docker):
  - Module: `./gradlew :product-api:test`
  - Single test: `./gradlew :product-api:test --tests "ru.innotech.productapi.adapters.controller.ProductControllerTest"`
- Linter:
  - Format everything: `./gradlew spotlessApply` — Spotless + palantir-java-format (4-space indent, 120 cols; import order: static, `java/javax/jakarta`, `org`, `com`, `ru`)
  - Verify formatting: `./gradlew spotlessCheck`
  - Static analysis: `./gradlew :<module>:checkstyleMain` / `checkstyleTest` — config in `config/checkstyle/checkstyle.xml`, reports in `build/reports/checkstyle/`, also wired into `check`
  - `checkstyle*` tasks require the module to compile, so they fail on the skeleton modules below; `spotless*` works everywhere.
- WARNING: a root `./gradlew build` / `bootJar` FAILS — see Module layout.

## Module layout — 8 subprojects, only 4 are runnable

`settings.gradle` lists 8 modules, but only 4 are real services (each has its own `build.gradle` + a `@SpringBootApplication`):

- `config-server` — Spring Cloud Config Server (8888)
- `eureka-server` — service discovery (8761)
- `gateway-api` — WebFlux API gateway (8080)
- `product-api` — the one implemented CRUD service (8080 in-container, 8081 exposed)

`order-api`, `order-orchestrator`, `payment-api`, `inventory-api` are source-only skeletons: they contain `src/main/java` but NO `build.gradle`, NO `@SpringBootApplication`, NO `application.yml`. Their code imports Spring Data/Kafka/Lombok that is never declared, so a root `./gradlew build` / `bootJar` (and their `checkstyle` tasks) cannot compile them (the `subprojects` block still applies the Java plugin to them). Treat them as WIP — build/run only the four configured services.

## Code conventions

Engineering rules (TDD, class layout, dependency injection) live in `.opencode/rules/*.md` — they are auto-loaded by OpenCode and are mandatory.

- Package root `ru.innotech.<modulename>`; per-service layout: `core/` (model, service, mapper, exception) vs `adapters/` (controller, repository, kafka, feign).
- Standard Spring suffixes: `ProductController`, `ProductService`, `ProductRepository`, `XxxMapper` (MapStruct), `XxxConfig`, `XxxProperties`. DTOs live under `adapters/**.dto`; Kafka payload DTOs under `core/model/shared/`.
- Lombok + MapStruct are the standard (versions pinned in root `build.gradle` `dependencyManagement`). Java 21 syntax is available — use records/switch expressions where they clarify.
- Formatting is owned by Spotless — never hand-format, run `spotlessApply` after edits. Checkstyle owns hygiene (naming, imports, braces). Suppressing a rule is allowed only with a reason: `@SuppressWarnings("checkstyle:RuleName")`.
- Runtime config lives in the external config repo (see Architecture notes); this repo only carries `application.yml` (name/port) and `application-local.yml` (local dev).

## Testing quirks

- Only `product-api` has tests. Integration tests extend `AbstractIntegrationTest` and use Testcontainers `PostgreSQLContainer("postgres:12.3")` — a running Docker daemon is required.
- The external discount service is mocked with WireMock (`@AutoConfigureWireMock(port = 0)`), not Testcontainers.
- Test context loads the real app class: `@ContextConfiguration(classes = ProductApiApplication.class)`.

## Architecture notes

- `product-api` calls an external discount service over Feign: `@FeignClient(name = "discout-api")` (sic). The `discout` typo is consistent between the client name and test property `spring.cloud.openfeign.client.config.discout-api.url` — don't "fix" it without updating both.
- Config is externalized: services pull config from the Config Server, which clones a user-specific git repo (`spring.cloud.config.server.git.uri`) with search path `{application}`. Runtime config lives in that repo, not here — this repo only has `application.yml` (name/port) and `application-local.yml` (local dev: Eureka on localhost, static gateway routes).
- Order saga: the four skeleton services talk over Kafka (event-sourced `order-api` + transactional outbox; orchestrated by `order-orchestrator`). Kafka payload DTOs under `core/model/shared/` are duplicated verbatim in each module (no shared library) — keep them in sync when editing.
- Observability infra (docker-compose): Eureka, Kafka+Zookeeper, PostgreSQL, MongoDB (`order-events`), OTel Collector → Jaeger (traces), Prometheus + Grafana (`/actuator/prometheus`), Fluent Bit → Elasticsearch → Kibana (logs).

## Agent rules

### Branches & commits

- Branch off `main`: `feature/<short-name>`; homework tasks: `HW-<n>` (matches existing history).
- Commits follow Conventional Commits: `feat:`, `fix:`, `docs:`, `refactor:`, `test:`, `chore:` — lowercase imperative summary. Older history does not follow this rule — never rewrite or force-push existing history.
- Before committing: `./gradlew spotlessCheck :<module>:checkstyleMain` plus the module's tests. Every commit must keep the four runnable services buildable.

### Forbidden for agents

- Do NOT "fix" the `discout` typo in `@FeignClient(name = "discout-api")` — it matches the test property `spring.cloud.openfeign.client.config.discout-api.url`; change both sides together or not at all.
- Do NOT touch the skeleton services (`order-api`, `order-orchestrator`, `payment-api`, `inventory-api`) and do NOT try to make a root `./gradlew build` pass — they are WIP by design.
- Do NOT edit Kafka DTOs under `core/model/shared/` in a single module — they are duplicated verbatim across modules (no shared library); keep all copies in sync.
- Do NOT bump Java / Spring Boot / Spring Cloud / Gradle versions or add dependencies/plugins/modules without an explicit task.
- Do NOT commit secrets or a real config-repo URI: `SPRING_CLOUD_CONFIG_SERVER_GIT_URI` stays a placeholder (runtime config lives in a user-specific external git repo).
- Do NOT add Checkstyle rules that fight the formatter (indentation, whitespace) — formatting belongs to Spotless.
