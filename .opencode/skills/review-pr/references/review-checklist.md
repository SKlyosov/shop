# PR review checklist (grounded in this repo)

## Gate commands (no CI — run them yourself)

```
./gradlew :<module>:bootJar
./gradlew :<module>:test            # product-api only today; needs Docker
./gradlew spotlessCheck :<module>:checkstyleMain :<module>:checkstyleTest
```

## Blockers — request changes immediately

- [ ] Touches `order-api` / `order-orchestrator` / `payment-api` /
      `inventory-api`, or attempts a root `./gradlew build`.
- [ ] Edits one copy of a `core/model/shared/` Kafka DTO without the others.
- [ ] Fixes `discout-api` on one side only (Feign client ↔
      `spring.cloud.openfeign.client.config.discout-api.url`).
- [ ] Bumps Java/Spring Boot/Spring Cloud/Gradle or adds deps/plugins/modules
      without an explicit task.
- [ ] Secrets, tokens, or a real config-repo URI in the diff
      (`SPRING_CLOUD_CONFIG_SERVER_GIT_URI` stays a placeholder).
- [ ] `bootJar` or module tests fail; four runnable services must stay
      buildable.
- [ ] Existing history rewritten / force-pushed; commit subjects are not
      Conventional Commits.
- [ ] Business logic changed without tests; bugfix without a regression test
      that fails on the unfixed code.

## Idiom checks (compare with `ProductService`, `CustomExceptionHandler`)

- [ ] Logic lives in `core/service`; controllers thin; repositories hold only
      queries.
- [ ] Constructor injection only (`@RequiredArgsConstructor`); field
      `@Autowired` allowed solely in `AbstractIntegrationTest`.
- [ ] One top-level class per file, production and tests.
- [ ] Logging: `@Slf4j`, `"<Op>: <event>"`, MDC `op`/`productId`/`batchSize`
      via `putCloseable`; error path = metric + `log.error` + rethrow.
- [ ] `metricsService.incrementErrorCounter(op)` on every new failing path.
- [ ] New exceptions are top-level in `core/exception` with a handler in
      `CustomExceptionHandler` and the right HTTP status.
- [ ] `@Transactional` on writes, `readOnly = true` on reads, at service level.
- [ ] resilience4j `fallbackMethod` signature = guarded method + exception;
      `RequestNotPermitted` → `TooManyRequestsException`, others rethrown.
- [ ] DTOs are records under `adapters/**.dto`; no entities in responses.
- [ ] Formatting not argued by hand: formatting problems are solved by
      `./gradlew spotlessApply`; Checkstyle suppressions carry a reason.

## Test-quality checks

- [ ] Unit tests: `MockitoExtension`, `@Mock`/`@InjectMocks`, JUnit
      `Assertions` (no AssertJ imports).
- [ ] Integration tests extend `AbstractIntegrationTest`; no second base
      class, no `@SpringBootTest` without it, no per-test containers.
- [ ] Fixtures from the module `*TestUtil`; no ad-hoc entity builders.
- [ ] External HTTP stubbed with WireMock (not Testcontainers).
- [ ] Mutating endpoints assert repository state, not just the HTTP status.
- [ ] No deleted/weakened tests without a stated reason in the PR.

## Comment templates

- Blocker: "Blocking: <rule>. <what to change>. E.g. <replacement snippet>."
- Should: "This deviates from the house idiom — see `<ReferenceClass>`: <what
  differs> and why it matters (<cost>)."
- Nit: "Optional: <suggestion>."
- Formatting: "Run `./gradlew spotlessApply`; formatting is owned by Spotless."
