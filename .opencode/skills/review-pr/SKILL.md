---
name: Review PR
description: >
  Review a pull request or branch diff in this repo against the project's real
  standards: scope guards (skeleton modules, version bumps, secrets, Kafka DTO
  sync, the discout-api typo pairing), code idioms (core/adapters layering,
  constructor injection, MDC logging, error metrics, transactions,
  resilience4j), TDD test coverage, and local verification (Spotless,
  Checkstyle, module tests, bootJar) because there is no CI. Load when reviewing
  a PR, a diff, or changes before merge.
---

# Review PR

## There is no CI — the review is the gate

This repo has no CI. Before approving, run locally what a pipeline would run:

```
./gradlew :<module>:bootJar          # the service still builds
./gradlew :<module>:test             # only product-api has tests today
./gradlew spotlessCheck :<module>:checkstyleMain :<module>:checkstyleTest
```

A PR that fails any of these is `Request changes`, regardless of how the code
reads. Formatting failures are not comments on style — ask for
`./gradlew spotlessApply` (Spotless owns formatting; never hand-format or
nitpick whitespace).

## 1. Read the diff before the code

- Diff against `main` (branching convention: `feature/<short-name>`, homework
  `HW-<n>`). Map every touched file to a module and a layer
  (`core/` = model, service, mapper, exception; `adapters/` = controller,
  repository, feign, kafka; DTOs in `adapters/**.dto`).
- Understand the intent in one sentence first; if you cannot, that is the first
  review comment ("what behavior does this change?").
- Judge the change against its intent, not against imaginary scope.

## 2. Scope guards — request changes on sight

These are standing rules from AGENTS.md; a PR violating them is blocked until
fixed:

- **Skeleton modules**: changes to `order-api`, `order-orchestrator`,
  `payment-api`, `inventory-api`, or anything that tries to make a root
  `./gradlew build` pass. They are WIP by design.
- **Kafka payload DTOs** under `core/model/shared/`: they are duplicated
  verbatim across the four saga modules (no shared library). An edit to one
  copy without the others is a blocker — all copies must change in the same
  commit.
- **The `discout` typo**: `@FeignClient(name = "discout-api")` and the test
  property `spring.cloud.openfeign.client.config.discout-api.url` move
  together. Fixing only one side breaks tests — blocker.
- **Version/dependency changes**: Java, Spring Boot, Spring Cloud, Gradle
  bumps or new dependencies/plugins/modules without an explicit task —
  reject.
- **Secrets / config-repo URI**: real URIs, credentials, tokens in diffs;
  `SPRING_CLOUD_CONFIG_SERVER_GIT_URI` must stay a placeholder. Runtime config
  belongs to the external config repo, not here.
- **Runnable services stay buildable**: any change breaking `bootJar`/tests of
  `config-server`, `eureka-server`, `gateway-api`, `product-api` is a blocker.
- **History**: rewritten/force-pushed existing history is a blocker.
  Commits must follow Conventional Commits (`fix:`, `feat:`, `docs:`, ...).

## 3. Code idioms — judge the Java against the real code

Compare against `ProductService`, `CustomExceptionHandler`, `ProductMapper`
(the reference implementations):

- **Layering**: business logic in `core/service`, controllers thin, no logic
  in controllers/repositories beyond queries. New packages match
  `core/` vs `adapters/` layout and root `ru.innotech.<module>`.
- **Naming**: standard suffixes `Controller`/`Service`/`Repository`/
  `Mapper` (MapStruct)/`Config`/`Properties`.
- **DI**: `private final` fields + `@RequiredArgsConstructor`. `@Autowired` on
  a field (or setter injection) anywhere except `AbstractIntegrationTest` is a
  change request.
- **Classes**: one top-level class per file; inner/nested/anonymous-extension
  classes anywhere (production or tests) are a change request.
- **Logging**: `@Slf4j`, format `"<Operation>: <what happened>"`, MDC context
  (`op`, `productId`, `batchSize`) via `putCloseable` in a try-with-resources.
  `log.error` + swallow (no rethrow) is a change request; `e.getMessage()`
  without the stack trace where diagnosis needs it is worth a comment.
- **Error metrics**: error paths call `metricsService.incrementErrorCounter(op)`
  then rethrow — a new failing path without a metric loses Grafana visibility.
- **Errors**: domain exceptions are top-level classes in `core/exception`,
  mapped in `CustomExceptionHandler` returning `ExceptionResponse`; new
  handlers follow the existing one-per-exception pattern with the right HTTP
  status.
- **Transactions**: `@Transactional` on writes, `readOnly = true` on reads,
  placed at the service layer (not controllers).
- **Resilience4j**: `fallbackMethod` signature must mirror the guarded method
  plus the exception parameter; `RequestNotPermitted` →
  `TooManyRequestsException`, everything else rethrown.
- **DTOs**: records under `adapters/**.dto`; no domain entities leaking out of
  `core/` into controller responses.
- **Java 21**: records/switch expressions welcomed where they clarify;
  stream chains that hide a simple loop are a nit.

## 4. Tests — TDD expectations

- Changed or new business logic ships with tests; a bugfix ships with a
  regression test that fails without the fix. No test = change request (this
  is the repo's TDD rule, not a preference).
- Tests follow the house idioms (see the `write-test` skill): unit via
  `MockitoExtension` + `@Mock`/`@InjectMocks` + JUnit `Assertions`, integration
  via `AbstractIntegrationTest` (no second base class, no per-test containers),
  fixtures in the module's `*TestUtil`, external HTTP via WireMock stubs.
- Watch for tests that pass vacuously: asserting only HTTP 200 where the old
  code asserted repository state; `verifyNoInteractions` on the wrong mock;
  deleted tests without a replacement.

## 5. Write the review

- Every comment anchored to a specific line, with a concrete suggestion
  (show the replacement code, not "consider improving").
- Classify explicitly:
  - `blocker` — scope guards above, failing build/tests, swallowed exceptions,
    missing required test, DTO desync;
  - `should` — idiom deviations that cost maintainers later (wrong layer,
    missing `readOnly`, log format drift);
  - `nit` — optional polish; say it is optional.
- Tone: on the code, not the author; no sarcasm; explain the *why* by pointing
  at the reference implementation ("match `ProductService.deleteProduct`").
- Result: `Approve` only with zero open blockers; `Request changes` otherwise,
  listing the blockers first.

## Condensed checklist

Read `references/review-checklist.md` next to this file for the gate commands,
the blocker list, the idiom checks, and ready-made comment templates.
