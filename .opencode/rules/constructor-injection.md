# Constructor injection only

- Dependencies are `private final` fields injected via the constructor. Prefer Lombok
  `@RequiredArgsConstructor` — the codebase standard.
- Field injection (`@Autowired`/`@Resource` on a field) and setter injection are NOT allowed
  in production code.
- The only accepted exception is `AbstractIntegrationTest` (Spring test wiring), which keeps
  field `@Autowired` by convention.
