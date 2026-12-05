# Developer guide

Read Blueprint §2–7 first. This guide is the practical "how" for this codebase.

## Adding a feature to an existing module

Worked example: the code for `POST /api/v1/los/applications/{id}/cancel`.

1. **Request record** in `web/request/` with Bean Validation (`CancelApplicationRequest`).
2. **Command** in `application/Commands.java`; the web layer maps request → command.
3. **Use-case method** in the `application` service, annotated `@Transactional`:
   load with `findByIdForUpdate`, check data scope, validate with masters/product APIs,
   change the aggregate via a domain method, `audit.record(...)`, publish events.
4. **Domain rule** inside the entity or `ApplicationStateMachine` — never in the controller.
5. **Controller method** with `@PreAuthorize("hasAuthority('MODULE:ACTION')")`, returning `ApiResponse<…>`.
6. **New permission?** Add a Flyway migration inserting into `sec_permission` and `sec_role_permission`
   (see `V202612011100__platform_masters_admin_permission.sql`). Never edit an applied migration.
7. **Error codes:** add a constant to the module's `*Errors` class and to `docs/ERROR_CODES.md`.
8. **Tests:** unit test for domain rules; MockMvc integration test (extend `PostgresIntegrationTest`).

## Adding a new module (e.g. `los/kyc`)

1. Copy the template from Blueprint §7.2:
   `los/kyc/{package-info.java, api/, api/event/, web/, application/, domain/, infrastructure/}`.
2. `package-info.java`: `@ApplicationModule(displayName = "LOS KYC")`.
3. `api/package-info.java`: `@NamedInterface("api")`; `api/event/package-info.java`: `@NamedInterface("events")`.
4. Tables: `db/migration/los/V<yyyyMMddHHmm>__los_kyc_<desc>.sql`, prefix `los_`.
5. Listen to other modules' events with `@ApplicationModuleListener`
   (e.g. `ApplicationSubmittedEvent` to start KYC checks).
6. Run `./mvnw test -Dtest=ModularityTest` — fix every violation before opening a PR.

## Rules enforced by the build (`ModularityTest`)

| Rule | Why |
|---|---|
| Modules use only other modules' `api` | keeps a future microservice split possible |
| No `LocalDate.now()` / `LocalDateTime.now()` | use `BusinessDateService.today()` (business date ≠ calendar date) |
| No `double` / `float` fields | money is `BigDecimal` / `Money` |
| No `@Transactional` on controllers | transactions belong to use-cases |
| `web` never touches repositories | controllers call services |
| No public setters on entities | state changes go through domain methods |
| No field injection | constructor injection (`@RequiredArgsConstructor`) |

## Conventions (Blueprint 7.3–7.4)

* Names: `LoanApplication` (entity), `los_application` (table), `ApplicationService`, `ApplicationApi`,
  `CreateApplicationRequest`, `ApplicationSubmittedEvent`, error code `LOS-104`.
* REST: `/api/v1/<product>/<resource>` plural kebab-case. POST for searches containing PII.
* Lombok: only `@Getter`, `@RequiredArgsConstructor`, `@Builder`.
* Never log or audit raw PII. Records holding PII override `toString()` (see `PersonData`).
* Configuration, not code: no `if (product == "HOME_LOAN")`. Put the rule in a config table.
* Golden data: financial calculators get a CSV under `src/test/resources/golden/` with values supplied
  by the business team; must match to the paisa.

## Git (Blueprint 7.7)

Branches `feature/LOS-123-short-desc`; commits `LOS-123: add deviation approval API`; at least one
reviewer, plus the Tech Lead for financial-core modules. CI must be green (`.github/workflows/ci.yml`).

## Definition of Done (Blueprint 15.2)

- [ ] Module template followed; `ModularityTest` green
- [ ] Money as `Money`/`BigDecimal`; dates via `BusinessDateService`; nothing product-specific hardcoded
- [ ] Request validation + business validation + documented error codes
- [ ] `@PreAuthorize` + data scope (+ maker-checker where applicable)
- [ ] Audit entries written
- [ ] PII masked in logs/responses; sensitive columns encrypted
- [ ] Flyway migration added (backward compatible for rollback)
- [ ] Unit + integration tests; golden-data tests for financial logic
- [ ] OpenAPI (`@Operation`) annotations updated
- [ ] Docs updated if any rule/behaviour changed

## Quality gates (`mvn verify`)

| Gate | Phase | Config | Fails when |
|---|---|---|---|
| Checkstyle | validate | `config/checkstyle.xml` | empty catch, equals without hashCode, String ==, missing braces, star / unused imports, System.out / printStackTrace, lines > 160 |
| Tests + Modulith + ArchUnit | test | `ModularityTest`, `LookupIndexIntegrationTest` | module cycle, rule breach, unindexed lookup column |
| JaCoCo | verify | `pom.xml` | < 75% lines overall or < 90% in a financial-core package |
| SpotBugs + FindSecBugs | verify | `config/spotbugs-exclude.xml` | any new finding |

Adding a SpotBugs exclusion: match the exact class and method, and write the reason above it. Never exclude a whole bug
category for one finding.
