---
name: Fix Issue
description: >
  Diagnose and fix a bug or reported issue in this repo's Spring services the way
  the project expects: reproduce with a failing test first (TDD), fix the root
  cause following the established code conventions (layered core/adapters, MDC
  logging, error metrics, RestControllerAdvice, resilience4j), verify with module
  tests + Spotless + Checkstyle, ship as a conventional `fix:` commit. Load when
  fixing a bug, a failing test, or addressing any reported defect.
---

# Fix Issue

## Scope first

Map the issue to a module before touching code:

- Runnable services: `config-server`, `eureka-server`, `gateway-api`, `product-api`.
  Only `product-api` is fully implemented — most fixes land there.
- Skeleton modules (`order-api`, `order-orchestrator`, `payment-api`,
  `inventory-api`) are WIP and compile-fail by design. Do NOT "fix" them, do NOT
  try to make a root `./gradlew build` pass.
- Runtime config lives in the external config repo (cloned by `config-server`),
  not here. If the issue is behavior differences between environments, compare
  `application.yml`/`application-local.yml` in this repo against that repo's
  config before changing code.

## Workflow

### 1. Reproduce before you fix (TDD)

- Write a failing test that reproduces the exact reported behavior (red). Load
  the `write-test` skill for the project's test idioms — unit
  (`MockitoExtension`) or integration (`AbstractIntegrationTest`, Testcontainers
  PostgreSQL 12.3 + WireMock, Docker daemon required).
- Run it: `./gradlew :product-api:test --tests "<fqcn>"` and confirm it fails for
  the reported reason, not for an unrelated one.
- If the bug cannot be expressed as a test (startup, infra), gather evidence
  first: logs go through Fluent Bit → Elasticsearch → Kibana, traces to Jaeger,
  metrics to Grafana (all in docker-compose). A fix without a reproducible
  signal is a guess.

### 2. Find the root cause

- Read the path the request takes: `adapters/controller` → `core/service` →
  `adapters/repository` / `adapters/discount` (Feign). The service layer is where
  behavior lives; controllers stay thin.
- Fix the cause, not the symptom. No defensive workarounds, no swallowed
  exceptions, no silent defaulting where the codebase throws.

### 3. Apply the fix in the project's idiom

Match `ProductService` / `CustomExceptionHandler` / `ProductMapper` exactly:

- Dependencies: `private final` + `@RequiredArgsConstructor`. Field injection
  only where the codebase already has it (`AbstractIntegrationTest`).
- Logging: `@Slf4j`, message format `"<Operation>: <what happened>"`, wrap work
  in MDC context (`op`, `productId`, `batchSize`) the way every service method
  does. Error path = `metricsService.incrementErrorCounter("<op>")` + `log.error`
  + **rethrow** — never log-and-continue.
- Errors: throw from `core/exception` (`NotFoundException`, `TooManyRequestsException`,
  `CustomException`); map to HTTP in `CustomExceptionHandler` (`@RestControllerAdvice`),
  one handler method per exception returning `ExceptionResponse`.
- Resilience4j: a `fallbackMethod` must mirror the protected method's signature
  plus the exception parameter (see `getProductFallback`); translate
  `RequestNotPermitted` to `TooManyRequestsException`, rethrow everything else.
- Transactions: `@Transactional` on writes, `@Transactional(readOnly = true)` on
  reads, at the service layer.
- DTOs stay records under `adapters/**.dto`; one top-level class per file — no
  inner/nested classes anywhere.
- Formatting is Spotless's job (`./gradlew spotlessApply`), hygiene is
  Checkstyle's — never hand-format, no rule suppression without a reason
  (`@SuppressWarnings("checkstyle:RuleName")` + comment).

### 4. Hard constraints (from AGENTS.md)

- Do NOT rename the `discout-api` Feign client or its test property
  `spring.cloud.openfeign.client.config.discout-api.url` — change both sides
  together or not at all.
- Do NOT edit Kafka payload DTOs under `core/model/shared/` in a single module:
  they are duplicated verbatim across `order-api`, `order-orchestrator`,
  `payment-api`, `inventory-api`. Fix all copies in the same commit or leave them.
- Do NOT bump Java / Spring Boot / Spring Cloud / Gradle versions or add
  dependencies/plugins without an explicit task.
- Do NOT commit secrets; `SPRING_CLOUD_CONFIG_SERVER_GIT_URI` stays a placeholder.

### 5. Verify green

- The regression test now passes; run the whole module suite:
  `./gradlew :product-api:test` (add other runnable modules once they have tests).
- `./gradlew spotlessApply`, then `./gradlew spotlessCheck :product-api:checkstyleMain :product-api:checkstyleTest`.
- `./gradlew :product-api:bootJar` (or `compileJava`) — every change must keep
  the four runnable services buildable.
- Re-check the fix did not change unrelated behavior: the old tests must pass
  unchanged unless the issue explicitly redefines the behavior.

### 6. Deliver

- Branch off `main`: `feature/<short-name>` (homework tasks: `HW-<n>`, matching
  existing history).
- One focused commit (or a small series): `fix: <lowercase imperative summary>`,
  e.g. `fix: return 404 when discount api rejects update`. Body: root cause +
  what the regression test covers. Never rewrite or force-push existing history.
- If the fix changes behavior the README/AGENTS.md describe, update the docs in
  the same commit.

## Detailed checklist

Read `references/fix-checklist.md` next to this file for the condensed checklist
and copy-paste idioms: the error-path block, "not found" + handler pattern,
resilience4j fallback signature, and where to look in the observability stack.
