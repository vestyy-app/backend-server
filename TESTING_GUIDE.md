# Vestio Backend - Testing Guide

## Organization and naming

All tests live under `src/test/java/com/vestyy/backend` and run through Gradle's standard `test` task. Controller and service integration tests are organized by component, then domain, with a separate package for named business flows.

| Type | Package | Naming | Scope |
| --- | --- | --- | --- |
| Controller tests | `controller.<domain>` | `<ControllerName>Test` | HTTP contracts, validation, authentication, and error mapping |
| Service integration tests | `service.<domain>` | `<ServiceName>IT` | Services with the database and transaction boundaries |
| Business flows | `flow.<domain>` | `<FlowName>FlowIT` | Scenarios spanning services or endpoints |
| Isolated unit tests | Subject's package | `<SubjectName>Test` | Mock-only service tests and other isolated logic |

Use the actual production class name: `AuthControllerTest` tests `AuthController`, and `AuthServiceIT` tests `AuthService`. Group related endpoint cases inside that controller's class using `@Nested`, such as `ListingControllerTest.Search`. Security and application-context integration checks also use the `IT` suffix in their respective packages.

A flow gets its own class named for the behavior, such as `SignupFlowIT`, `AccountActivationFlowIT`, `PasswordResetFlowIT`, `OfferAcceptanceFlowIT`, or `ChatMessagingFlowIT`. Put these in the matching `flow.<domain>` package, such as `flow.auth` or `flow.offer`. Tests for one service belong in its service integration class; scenarios spanning services or endpoints belong in the corresponding flow class.

Mock-only service tests such as `S3AssetsServiceTest` use the `Test` suffix. Controller tests still use a real Spring context and H2; the organization describes what they verify rather than requiring every test to be isolated.

Standalone database persistence, schema and migration test suites have been removed.
Keep controller, service and business-flow coverage, along with focused security,
configuration, serialization and event-contract tests. Listing validation coverage
lives in `ListingServiceIT` and exercises actual create/update calls; HTTP boundary
checks remain in `ListingControllerTest`. Application tests still initialize their
databases through the real Liquibase changelog; this is not
a dedicated migration-upgrade or rollback test suite.

## Running tests

```bash
# All controller, unit, service integration, and flow tests
./gradlew test

# All tests, coverage, SpotBugs, and formatting checks
./gradlew check

# A single controller, service, or flow
./gradlew test --tests '*AuthControllerTest'
./gradlew test --tests '*AuthServiceIT'
./gradlew test --tests '*PasswordResetFlowIT'

# Coordinated checks against the sibling shared-core checkout
./gradlew --include-build ../shared-core test --tests '*ListingServiceIT'
./gradlew --include-build ../shared-core test
./gradlew --include-build ../shared-core check
```

JUnit XML and HTML reports are under `build/test-results/test` and `build/reports/tests/test`. JaCoCo runs after the test task and produces coverage under `build/reports/jacoco/test`.

CI runs the standard test task, JaCoCo coverage, Spotless, and SpotBugs for production and test code.

## Base classes and fixtures

### Controller tests

Extend `AbstractControllerTest` from `src/test/java/com/vestyy/backend/controller/common`. It provides `mockMvc`, `objectMapper`, database cleanup, a default user and catalog data, and mocked Cognito and event publishing clients.

Use `authenticatedUser(testUser)` to authenticate a request with the user's UUID:

```java
import com.vestyy.backend.controller.common.AbstractControllerTest;

class MyControllerTest extends AbstractControllerTest {
    @Test
    void returnsTheCurrentProfile() throws Exception {
        mockMvc.perform(get("/api/profile")
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isOk());
    }
}
```

`controller.offer.AbstractOfferControllerTest` adds shared offer fixtures for `OfferControllerTest`, `UserOfferControllerTest`, and the HTTP offer lifecycle flow.

### Service integration tests and flows

Extend `AbstractServiceIT` from `src/test/java/com/vestyy/backend/service/common`. It uses `@SpringBootTest` and the `test` profile, cleans the database before and after each test, and supplies `createTestUser`, `createTestListing`, and catalog fixtures. `setupSecurityContext(testUser)` or `setupSecurityContext(userId)` authenticates service calls with the user UUID.

```java
import com.vestyy.backend.service.common.AbstractServiceIT;

class MyServiceIT extends AbstractServiceIT {
    @Autowired
    private MyService service;

    @Test
    void performsTheOperation() {
        service.doSomething();
    }
}
```

Use transactions where appropriate for the behavior. Tests verifying commit, rollback, post-commit publishing, or persisted failed PIN attempts must allow the service's actual transaction boundaries to execute rather than wrapping the scenario in a test transaction.

## Database and external systems

Most tests use H2 configuration in `src/test/resources/application.yaml`. Liquibase applies the real migrations during application startup. Cognito and external event publishing are mocked by the base classes; tests needing different responses can stub their inherited clients.

PostgreSQL-specific search and recommendation flow tests use PostgreSQL 17
Testcontainers and skip when Docker is unavailable. Their packages follow the same domain layout.

## Store coverage

Authentication and authorized user/store context retain focused security coverage:

```bash
./gradlew --include-build ../shared-core test --tests '*ApiAuthenticationInterceptorTest'
```

These checks cover authenticated sessions and authorized user/selected/path store IDs.
Dedicated logger and telemetry test suites are omitted at the user's request.

Run the store HTTP tests, endpoint annotation checks and
account-deletion checks together:

```bash
./gradlew test --tests '*controller.store.*' --tests '*ApiAuthenticationInterceptorTest' --tests '*ProfileDeletionControllerTest'
```

`StoreControllerTest` covers role changes, immediate revocation, personal/store
isolation, forged creator IDs, request validation and anonymous administration.
The existing store tests cover creation, Owner/Manager permissions, images,
listing mutations, offers, conversations and realtime revocation.
Store account-deletion controller tests also verify transaction rollback and asset cleanup boundaries.

## Local application

The `local` profile uses dev PostgreSQL and Cognito. Liquibase applies pending migrations, then the application provisions default dev accounts. Startup skips SQL seeding.

```bash
./gradlew bootRun --args='--spring.profiles.active=local'
```

## Category cache coverage

`CatalogServiceIT` checks service-level category tree reuse, descendant expansion
across levels, immutable cached IDs, root/exact/unrestricted filter isolation and
reload after eviction. Controller and service fixtures clear both local category
caches when resetting catalog rows, preventing cached IDs and DTOs from leaking
between scenarios. `CategoryControllerTest` retains the HTTP hierarchy contract.

## Summary and upload memory regressions

`UserOfferControllerTest` and `ChatControllerTest` enable Hibernate statistics for
focused HTTP regressions asserting that summary reads do not load managed offer,
listing, chat or message entities or fetch entity collections. Their existing
contract tests cover pagination, covers, message ties and payloads; store tests
retain identity and revoked-manager checks. `AssetServiceTest` verifies bounded
signature reads, and `S3AssetsServiceTest` covers multipart streaming without
`getBytes()`, replay from the start on retry, stream closure and I/O/S3 failures.

Inline liked coverage lives in `ListingControllerTest` (authenticated/guest
responses, viewer isolation, recommendations, detail and password-change
revocation) and `ListingServiceQueryIT` (PostgreSQL projection query counts and
absence of listing/favorite entity or collection hydration). The query suite uses
Testcontainers and skips without Docker.

`CatalogServiceIT` verifies tree/descendant, city and size-group cache reuse and
reload after eviction. Catalog controller checks also warm the city/size service
cache before HTTP reads, ensuring controllers consume cached DTO lists correctly.
Shared service/controller fixtures clear all four catalog caches between tests.

## Offer history and member removal

`OfferCreationFlowIT` verifies refusal history, retry after refusal, pending and
accepted duplicate guards, and concurrent resubmission. `PostgresOfferCreationFlowIT`
runs those same business flows against PostgreSQL with the real changelog; it
skips without Docker. `StorePermissionsIT` covers removal notification recipients,
immediate revocation, idempotent removal and rollback when publication fails.
`StoreInvitationsIT` verifies both replies reach the original inviter, including
Manager inviters, without duplicate response events.

## Sold and relist coverage

`ListingServiceIT` covers `AVAILABLE -> SOLD` and `SOLD -> AVAILABLE` transitions,
idempotent repeats, invalid source statuses, personal and selected-store
OWNER/MANAGER authorization (including revoked managers), `LISTING_SOLD` /
`LISTING_RELISTED` activity on real transitions only, `listing-sold` offer
recipient selection (pending/accepted offers, favorite-only exclusion,
owner/actor exclusion, deduplication, cap and ordering) and publisher-failure
rollback, sold-detail and favorite visibility, offer/favorite/asset guards,
listing edit and delete while sold, and relist resuming pending offers.
`ListingControllerTest`
covers the HTTP boundaries (200/sold status, idempotency, 400 error codes,
401/403/404, store `X-Store-Id` header behavior, favorites, assets and public
store visibility) against PostgreSQL Testcontainers. `OfferControllerTest` covers
sold offer create/update/accept rejections while refusal, cancellation and relist
remain allowed. `ListingControllerTest` requires Docker and skips without it (its
two env-gated PostgreSQL search checks also skip unless `SPRING_DATASOURCE_URL`
points at PostgreSQL); the H2-backed `ListingServiceIT` and `OfferControllerTest`
runs remain available. Report skipped Docker coverage.
