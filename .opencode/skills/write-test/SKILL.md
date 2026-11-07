---
name: Write Test
description: >
  Write or update tests for this repo's Spring services following the established
  practices: TDD first, integration tests on AbstractIntegrationTest (Testcontainers
  PostgreSQL 12.3 + WireMock), Mockito unit tests, fixtures in *TestUtil classes.
  Load before writing any Java test in this repository.
---

# Write Test

## When this applies

Writing a new test or changing an existing one for a runnable service
(`config-server`, `eureka-server`, `gateway-api`, `product-api`). Only `product-api`
currently has a test setup (its own `build.gradle` + `AbstractIntegrationTest`); it is
the reference implementation — follow it exactly.

Never add tests to the skeleton modules (`order-api`, `order-orchestrator`,
`payment-api`, `inventory-api`): they have no `build.gradle` and do not compile.

## TDD is mandatory

- Write the failing test BEFORE implementing the feature or fixing the bug
  (red → green → refactor).
- New or changed business logic is not "done" without a test.
- Regression fix = a test that reproduces the bug first.

## Where tests live

- Mirror the production package of the class under test:
  `ru.innotech.<module>.adapters.controller.ProductControllerTest` →
  `src/test/java/ru/innotech/<module>/adapters/controller/ProductControllerTest.java`.
- Test fixtures (mock entities, request/response DTOs) go in one `@UtilityClass`
  per module at the test root package, e.g. `ProductTestUtil` in
  `ru.innotech.productapi`. Add a `xxxMock()` factory there instead of inline
  builders scattered across tests.
- One top-level class per file — no inner/nested classes in tests either.

## Two test styles

### Unit test (services in `core/`)

- `@ExtendWith(MockitoExtension.class)`, plain package-private `class XxxTest`.
- Dependencies: `@Mock` fields; class under test: `@InjectMocks`.
- Stubbing/verification with `Mockito.when`, `Mockito.verify(..., Mockito.times(n))`.
- Assertions: JUnit 5 `org.junit.jupiter.api.Assertions` (this codebase does not
  use AssertJ).

### Integration test (adapters: controllers, repositories)

- Extend `AbstractIntegrationTest` (in `adapters/controller`). Do NOT create a
  second base class or redeclare its annotations/containers in test classes.
- It already provides: `@Testcontainers`, `@AutoConfigureMockMvc`,
  `@AutoConfigureWireMock(port = 0)`, `@SpringBootTest(RANDOM_PORT)` with the
  Feign property pointing at WireMock, `@ActiveProfiles("test")`,
  `@ContextConfiguration(classes = {<Module>Application.class})`,
  PostgreSQLContainer `postgres:12.3` (reuse, sa/sa) wired via
  `@DynamicPropertySource`, and a `@BeforeEach` that calls `deleteAll()`.
- Injected fields there are field `@Autowired` — the single accepted exception to
  constructor injection; it stays by convention.
- Drive HTTP through the injected `MockMvc`:
  `mockMvc.perform(MockMvcRequestBuilders...(...).contentType(MediaType.APPLICATION_JSON))`
  then `andExpect`/`andExpectAll` with `MockMvcResultMatchers.status()/jsonPath(...)`.
- After a mutating endpoint, assert the real outcome against the injected
  repository (e.g. `productRepository.findById(...)`), not just the HTTP status.
- External HTTP dependencies (the discount API) are stubbed with WireMock
  `WireMock.stubFor(...)`, never Testcontainers.

## External discount service — do not rename

The Feign client is `@FeignClient(name = "discout-api")` (sic). The integration-test
property `spring.cloud.openfeign.client.config.discout-api.url` must keep matching it.
Never "fix" the typo on one side only.

## Test profile and config

- `spring.profiles.active=test` is forced on every `Test` task by the root
  `build.gradle` — do not set it in test classes.
- `src/test/resources/application-test.yml` disables Eureka/Config for the context;
  keep new module-specific overrides there. Do not re-enable discovery or the
  config server in tests.
- WireMock mapping/`__files` resources live under `src/test/resources/mappings/`
  and `__files/`.

## Running and finishing

- A running Docker daemon is required (Testcontainers).
- Module: `./gradlew :product-api:test`; single class:
  `./gradlew :product-api:test --tests "ru.innotech.productapi.adapters.controller.ProductControllerTest"`.
- Before finishing: `./gradlew spotlessApply` (Spotless owns formatting — never
  hand-format), then verify with `./gradlew spotlessCheck` and
  `./gradlew :product-api:checkstyleMain :product-api:checkstyleTest`, then rerun
  the module's tests.

## Detailed templates

Read `references/examples.md` next to this file for copy-paste skeletons of a unit
test, an integration test, a WireMock stub, and a fixtures utility.
