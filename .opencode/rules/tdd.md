# Test-Driven Development (TDD)

- Write the failing test BEFORE implementing a feature or fixing a bug (red → green → refactor).
- New or changed business logic is not "done" without a test.
- Follow the existing `product-api` test pattern: `AbstractIntegrationTest` + Testcontainers
  (PostgreSQL 12.3) / WireMock for the external discount service; tests run with
  `spring.profiles.active=test` (forced by the root `build.gradle`).
- Run them with `./gradlew :product-api:test` (a single test: `--tests "<fqcn>"`);
  a running Docker daemon is required.
