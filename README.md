# Vestyy Backend

Vestyy Backend is a Spring Boot application providing the RESTful API for the Vestyy platform. It handles user authentication, profile management, and item listings.

## Transactional email Lambda

The backend invokes the separate `email-function` project directly with AWS Lambda
`InvocationType=Event` using the nonblocking AWS `LambdaAsyncClient`. The email Lambda owns Resend, the shared French HTML
layout, all message templates and plain-text alternatives. The backend does not
load the Resend API key or render email; it only requests delivery through the Lambda.

Configure `EMAIL_LAMBDA_FUNCTION_NAME` with the environment's `live` alias ARN
and `EMAIL_ENABLED` (default `true`). Terraform publishes the alias ARN in the
backend's Parameter Store environment and injects it into production containers.
The caller's AWS credentials need `lambda:InvokeFunction` on that alias only.

Verification, account-confirmed welcome, password reset and password-changed
emails are requested after their database transaction commits. Rollbacks send
nothing. PIN events carry the database expiry, so delayed PIN requests are
skipped after expiry. Welcome delivery uses the account UUID; other auth messages
use their PIN/reset UUID as the stable delivery ID. The email Lambda passes a
message-type-prefixed idempotency key to Resend.

Invocation requests, acceptance and failures are logged with email type and user UUID
only. Recipients, PINs, template values and exception details are never logged.
The backend does not wait for AWS to accept the request; completion is handled by
the async client callback. Invocation failures do not fail committed account actions. There is no database
outbox: a crash or failed initial invocation after commit can lose a request.
Users can request another confirmation/reset PIN. Once AWS accepts a request,
Lambda retries delivery failures and sends exhausted requests to its failure
queue. See `email-function/README.md` for the contract and deployment sequence.

## HTTP logging

HTTP requests and responses are logged at INFO with method, path and payload sizes
in decimal KB below 1 MB, or MB at and above 1 MB (three decimal places; 1 KB =
1,000 bytes and 1 MB = 1,000,000 bytes). Response bytes are counted as application
output is forwarded, without retaining or copying the whole body. Writer output
uses only a small character-encoding buffer. Counts describe application bytes,
not compressed network traffic. Request size retains the existing bounded 1 MiB
content cache and describes bytes captured from the consumed request body, not
necessarily the entire upload. Response entries also include status and elapsed milliseconds. Request,
user and store IDs remain in MDC/exported metadata and are not repeated in HTTP
message bodies. Bodies, query strings and authentication headers are not printed
by the HTTP logger.

Actuator `/actuator/health` and its subpaths, including liveness and readiness,
are omitted from these request/response log entries. Their response bodies,
statuses, request IDs and request-ID MDC cleanup are preserved. Other routes
continue to log normally. This suppresses application HTTP log entries, not
OpenTelemetry health-request spans or metrics.

Each response carries `X-Request-Id`. A single canonical UUID supplied through that
header is reused; missing, malformed or duplicate values generate a new UUID.
The request ID is included in the logging MDC and default log pattern during the
synchronous request, then cleared/restored to prevent leakage between requests.
Async callbacks do not automatically inherit that MDC.

### Mapped Diagnostic Context (MDC)

During synchronous HTTP handling, the logging filter scopes `requestId`, `userId`
and `storeId` to the current request. The authentication interceptor sets identity
fields only after validating the user/session and store access. Store administration
uses the authorized target store. Anonymous requests have no identity MDC values.
Controller and service console/file logs use the exact pattern
`%d{HH:mm:ss} [%X{requestId}] [%X{userId}] %-5level %msg%n`.
Missing request/user IDs render as empty brackets. Store and trace/span context
remain available as structured OTLP fields.

The filter clears inherited request identity on entry and restores prior values on
exit, including failures and health requests. It leaves agent trace context intact.
MDC is thread-local; this does not propagate application identity into asynchronous
tasks. The OpenTelemetry Logback appender exports only `requestId`, `userId` and
`storeId` as additional MDC attributes; trace/span context uses native OTLP fields.

Default/deployed logging uses INFO for the root logger, `com.vestyy.backend` and
Spring Web. The local profile enables DEBUG only for `com.vestyy.backend`; Spring
Web remains at INFO. Infrastructure supplies `LOGGING_FILE_NAME` for file output.

## OpenTelemetry

The Docker image includes OpenTelemetry Java agent **2.34.0**, pinned by release
URL and SHA-256 checksum. The JVM loads it with `-javaagent`, independently of
`JAVA_TOOL_OPTIONS`, so the UTC setting and caller-supplied JVM options remain
available. The image excludes Gradle's plain JAR and runs the executable Boot JAR
as the existing non-root user.

The SDK is enabled by default and exports traces, application metrics and logs
over OTLP. Production infrastructure supplies the private host Alloy endpoint:

```dotenv
OTEL_SDK_DISABLED=false
OTEL_SERVICE_NAME=vestyy-backend
OTEL_EXPORTER_OTLP_ENDPOINT=http://host.docker.internal:4318
OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf
OTEL_TRACES_EXPORTER=otlp
OTEL_METRICS_EXPORTER=otlp
OTEL_LOGS_EXPORTER=otlp
OTEL_TRACES_SAMPLER=parentbased_always_on
OTEL_PROPAGATORS=tracecontext,baggage
OTEL_INSTRUMENTATION_MICROMETER_ENABLED=true
OTEL_INSTRUMENTATION_SPRING_BOOT_ACTUATOR_AUTOCONFIGURE_ENABLED=true
OTEL_RESOURCE_ATTRIBUTES=service.namespace=vestyy,deployment.environment.name=prod,cloud.region=ca-central-1,service.version=<image-tag>
```

The launch template adds Docker's `host.docker.internal:host-gateway` alias;
Alloy listens on the corresponding host bridge address, not public interfaces.
For other deployments, set the endpoint to a reachable collector address; Docker
container `localhost` does not reach a collector on the host.

The agent continues incoming W3C `traceparent` context and instruments supported
HTTP, JDBC and AWS SDK calls. Parent-based sampling preserves the upstream
decision, including unsampled Faro sessions. This does not create spans around
every service method or instrument the separate Lambda consumers.

The Java agent captures supported application/JVM/HTTP/database metrics and
Logback application logs. Alloy receives and forwards all three OTLP signals to
Grafana Cloud. Backend logs are not also tailed into Loki when OTLP is enabled,
avoiding duplicate application logs. Bootstrap logs and host metrics still come
from Alloy; application file logs continue to CloudWatch.

Spring Boot Actuator supplies Micrometer metrics. The image explicitly enables
the agent's Micrometer bridge and Actuator registry auto-configuration, which
are disabled by default in agent 2.x. These metrics use the agent's existing
OpenTelemetry SDK and OTLP exporter. Some Micrometer JVM/HTTP metrics overlap
with agent metrics; dashboards must select the intended metric/instrumentation
scope rather than sum both. Tracing and trace MDC are owned by the Java agent;
there is no separate Micrometer Tracing SDK/exporter in the application.

For one traced request, the intended path is browser Faro → Next.js on Vercel
(`@vercel/otel`) → Spring Boot on AWS (OpenTelemetry agent + Micrometer + MDC) →
PostgreSQL JDBC / supported downstream clients. HTTP boundaries propagate W3C
`traceparent`: the trace ID stays the same while each span has its own span ID.
Database spans describe JDBC calls made by this backend, not PostgreSQL server
internals. Other services need their own instrumentation to continue the trace.

OTLP log records carry trace/span context during active instrumented operations.
The console/file pattern prints `requestId` and `userId`; `storeId` is exported
as MDC metadata and trace/span IDs use native OTLP fields. Existing request-ID
validation and synchronous MDC lifecycle remain unchanged.
Logging levels remain INFO, and trace sampling still honors the upstream decision.
Enabling all signals does not enable DEBUG logs, record request bodies or create
custom business metrics automatically.

Grafana credentials belong to the host Alloy secret, never the application image
or container environment. See the infrastructure repository's
`docs/backend-tracing-rollout.md` for the coordinated release and validation steps.
These are local source changes, not proof of a deployed agent or live ingestion.

## Backend package organization

Java packages are organized by component, then domain. Production code lives under
`com.vestyy.backend`; tests mirror the same component/domain layout.

| Component | Example packages | Responsibility |
| --- | --- | --- |
| `controller` | `controller.listing`, `controller.auth` | HTTP endpoints and request handling |
| `service` | `service.listing`, `service.offer`, `service.asset` | Business operations and integrations |
| `repository` | `repository.listing`, `repository.catalog` | Persistence queries and search ranking |
| `entity` | `entity.listing`, `entity.user`, `entity.catalog` | Database mappings |
| `dto` | `dto.listing`, `dto.auth`, `dto.common` | API contracts and shared pagination |
| `mapper` | `mapper.listing`, `mapper.catalog`, `mapper.common` | Entity and projection mapping |
| `event` | `event.auth` | Account and email-event snapshots |
| `config` | `config.auth`, `config.listing`, `config.infrastructure` | Domain configuration and properties |
| `security` | `security.auth` | Authentication, authorization and current-user context |
| `http` | `http.common`, `http.common.exception` | Shared error contracts and exception handling |
| `persistence` / `migration` | `persistence.listing`, `migration.listing` | Entity lifecycle hooks and data backfills |

Domains include auth, user, catalog, listing, offer, chat, notification, email and asset.
Cross-domain utilities and shared test fixtures use `common` within their component.

## Listing color validation

Listing creation and update accept only the 13 colors already offered by the web
filter palette: Black, White, Gray, Brown, Beige, Red, Orange, Yellow, Green,
Neon Green, Blue, Purple and Pink. Public `GET /api/colors` returns the same
canonical list used by validation; this is a code-defined catalog, not a DB table.

Inputs are compared using Unicode compatibility normalization, case-insensitive
matching and collapsed Unicode whitespace. Recognized French/Arabic translations
and standard aliases are stored as canonical English names (`Noir` → `Black`,
`Grey` → `Gray`, `Vert fluo` → `Neon Green`). Unknown names, unsupported shades,
null/blank entries and duplicate canonical colors return HTTP 400; invalid values
are never silently dropped or guessed into the palette. Omitted/empty color lists
remain valid. Both the DTO and service enforce the rule, including internal
service calls. Existing records are not rewritten by this change.

The listing data agent selects supported structured values from actual-item photos
only, with per-color image observations in its review manifest. Marketplace color
metadata is not evidence. Finer visible shades belong in descriptions/observations
rather than new structured color names. The backend does not infer visual colors.

## Technologies

- **Java 17**
- **Spring Boot 3.3.5**
- **Spring Security & OAuth2 Resource Server**
- **AWS Cognito** (Authentication)
- **H2 / PostgreSQL** (Database)
- **Liquibase** (Database Migrations)
- **MapStruct** (Object Mapping)
- **Swagger/OpenAPI** (API Documentation)

## Getting Started

### Prerequisites

- JDK 17
- Gradle (included via `./gradlew`)

### Running the Application

To run the application locally with the default `local` profile:

```bash
./gradlew bootRun
```

The `local` profile is configured in `src/main/resources/application-local.yaml` and is activated by default in the `bootRun` task.

The local profile imports `DEV/PRIMARY_JDBC_URL` and the `DEV/COGNITO/*` secrets using the AWS default credentials chain. The PostgreSQL URL includes the database username and password. Dev and prod deployments receive their environment's values from the EC2 launch template.

### AWS assets and events

S3 assets use the `S3_ASSETS_BUCKET` environment variable. Objects are stored below the `users/` and `listings/` prefixes. SQS queue URLs are supplied through `SQS_USER_EVENTS_QUEUE_URL` and `SQS_LISTING_EVENTS_QUEUE_URL`. All AWS clients use the standard AWS credentials provider chain and `AWS_REGION` (defaulting to `ca-central-1`).

### API Documentation

Once the application is running, you can access the Swagger UI at:
[http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html)

## Local Development Profile

The local profile connects to dev PostgreSQL and Cognito. Liquibase applies pending schema migrations before Hibernate validates the schema. Startup provisions the default dev accounts. See [Local Users](./LOCAL_USERS.md) for sign-in details.

For AppSync publishing, only the `local` profile imports Parameter Store values
from `/DEV/` in `ca-central-1` (or `AWS_REGION`). The local YAML enables
Parameter Store and imports the path, exposing `APPSYNC_EVENTS_HTTP_ENDPOINT` and
`APPSYNC_EVENTS_REGION` as Spring properties using your
default AWS credentials or `AWS_PROFILE`. Your local identity needs
`ssm:GetParametersByPath` for that path and `appsync:EventPublish` for the dev
`chat` and `notifications` namespaces. Dev/prod continue to receive
`APPSYNC_EVENTS_HTTP_ENDPOINT` and `APPSYNC_EVENTS_REGION` as environment variables.
`EventsConfig` injects the resolved endpoint into the singleton publisher.
The production launch template supplies
`APPSYNC_EVENTS_HTTP_ENDPOINT=https://appsync.vestyy.com/event`; local development
reads `https://dev.appsync.vestyy.com/event` from `/DEV/APPSYNC_EVENTS_HTTP_ENDPOINT`.
These domains are managed by `aws-infra`. Apply the custom-domain infrastructure
before switching deployed publishers. Keep production configuration injected by
the launch template; the backend has no hardcoded endpoint or fallback and does
not read Parameter Store outside the `local` profile.
Pass the user's ID to `dispatchEvent` and handle its returned
`CompletableFuture` to observe publication failures.

## Documentation Guides

- **[Code Guide](./CODE_GUIDE.md)**: Overview of the project architecture, entities, and coding patterns.
- **[Testing Guide](./TESTING_GUIDE.md)**: Strategy and instructions for writing and running tests.
- **[Local Users](./LOCAL_USERS.md)**: Dev accounts and Cognito configuration for local development.

## Testing

Run the test suite using Gradle:

```bash
./gradlew test
```

All tests live under `src/test/java` and run with `test`, including controller tests, service integration tests, and named business flows. They use the shared H2 test configuration. See [TESTING_GUIDE.md](./TESTING_GUIDE.md) for naming and examples.

Run `./gradlew check` to run the tests, SpotBugs analysis, and Spotless Java
formatting checks. Use `./gradlew spotlessApply` to trim trailing whitespace
and add a final newline to Java files. SpotBugs reports findings without failing
the build. JaCoCo runs with the test suite and has no minimum coverage threshold.

For coordinated work against the sibling `shared-core` checkout, use
`./gradlew --include-build ../shared-core test` (with focused `--tests` patterns
as needed) and `./gradlew --include-build ../shared-core check`. PostgreSQL
Testcontainers suites require Docker and skip when Docker is unavailable; report
skipped Docker coverage separately.

- JaCoCo [HTML](build/reports/jacoco/test/html/index.html) and
  [XML](build/reports/jacoco/test/jacocoTestReport.xml) reports
- SpotBugs [application](build/reports/spotbugs/main.html) and
  [test](build/reports/spotbugs/test.html) reports

GitHub Actions runs all tests and the verification tasks.

## GitHub Actions

`.github/workflows/ci.yml` follows the image optimizer pipeline and calls
`vestyy-app/shared-workflows` for version calculation, Java 25 tests, packaging,
and Docker publishing. Pull requests to `main` run verification; pushes to
`main` also publish `vestyy/backend` to ECR and create the release tag after
publishing succeeds. After tagging, `infra-bump` opens a PR against `aws-infra`
`dev` to update `backend_image_tag` in `envs/dev/terraform.tfvars`. Manual runs
perform verification only.

Configure repository secrets `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, and
`INFRA_GITHUB_TOKEN` (release tagging and contents/pull-request write access to
`vestyy-app/cloud-infrastructure`), plus repository variables `AWS_REGION`
and `ECR_REGISTRY`, as described in the shared workflows setup guide. The
shared workflows repository must allow this repository to call its workflows.

Packaging uses `bootJar` so the Docker build receives only the executable
Spring Boot JAR. The existing GitLab pipeline remains available separately.
The dev infrastructure records the released backend version without provisioning
backend servers. Production deployment remains a separate promotion using the
production `backend_image_tag`.

### Health checks

Spring Boot Actuator exposes `/actuator/health`, `/actuator/health/liveness`, and
`/actuator/health/readiness` without authentication on the application port.
Responses omit component details; only health is exposed over HTTP.
The production ALB checks readiness and accepts only HTTP 200. Readiness returns
503 while the application refuses traffic and does not depend on shared external
services such as the database, avoiding instance replacement during a shared outage.
Release the backend image containing these endpoints and promote its tag alongside
the matching health-check configuration in `aws-infra`.

### Notification delivery

Listing creation saves a `listing-created` notification in the listing transaction.
The backend service saves and flushes the notification, then directly calls the
shared AppSync publisher and waits for completion on `/notifications/{userId}`.
Lambda uses the same direct-send flow for `listing-published` after image processing.
There are no internal notification events, dispatchers, listeners or outbox.

An AppSync failure propagates and rolls back the current notification and
listing/offer transaction. The send occurs before commit, so a later database
commit failure can leave a live event whose transaction did not commit.

The initial backend changelogs create the current notification schema directly,
including `user_id`, JSON `payload`, nullable `listing_id`, and UTC timestamps.
Initialize the backend database before starting Lambda.

Notification and event IDs use the same generated UUID. `user_id` references
the Cognito subject UUID stored directly in `users.id`; AppSync routes using that same ID.

### Notification inbox API

All notification endpoints require authentication. The user ID is resolved from
the current session; callers cannot select another user.

| Method | Endpoint | Response |
| --- | --- | --- |
| GET | `/api/notifications?page=0&size=20&unreadOnly=false` | `{items, page, size, totalElements, totalPages, unreadCount}` |
| GET | `/api/notifications/unread-count` | `{unreadCount}` |
| PUT | `/api/notifications/{id}/read` | Updated notification; 404 for missing or another user's ID |
| PUT | `/api/notifications/read-all` | 204; marks the current user's unread notifications read |

History sorts newest first, with UUID as the tie breaker. `page` is zero based;
`size` accepts 1–100. `unreadCount` always counts all unread notifications, including
those outside the selected page. Read operations are idempotent. Notifications
contain `id`, `userId`, `type`, `payload`, optional `listingId`, `readAt`, and `createdAt`, matching
the notification payload in AppSync events. Database timestamps use `TIMESTAMP WITH TIME ZONE`
and serialize as ISO 8601 UTC values ending in `Z`. The service sends notifications directly after saving and flushing them.

### User identity

`users.id` is the UUID from the Cognito `sub` claim. Signup and local account
provisioning use this ID directly; JWT requests look up users by primary key.
There is no separate Cognito-subject field or login-time identity linking.
Listings, offers, favorites, preferences, and notifications reference this same ID.

The initial schema uses Cognito subjects directly as `users.id` and references
them through `user_id`. Notification JSON uses `userId` in both the HTTP API and
AppSync payload. Publisher channels are `/<namespace>/<userId>`; clients read
this ID from the JWT `sub` claim.

### Shared notification contract

Notifications contain a user ID, `NotificationType`, arbitrary JSON `payload`,
optional `listingId`, ID and read/creation timestamps. JSON notification types
use lowercase kebab-case values such as `listing-created`, `listing-published`,
`listing-sold` and `offer-sent`; database enum values use uppercase names.
Generic notifications do not need a listing.

The shared `Event` envelope is `{id, type, payload, occurredAt}`. Its `EventType`
is `notification` or `chat`. Chat events use the concrete `ChatEvent.Payload` message contract.
For notification events, `payload` is the saved notification and the event ID
matches its ID. The canonical fixture is shared by common, backend and Lambda.

### Shared events library

Notifications, enums, realtime event payloads and the AppSync publisher use
`com.vestio:vestio-common:2.3.0` from GitHub Packages. Spring repositories and
notification services remain in this application. Shared JPA entities are included
in the application's entity scan.

For local builds, set the following in `~/.gradle/gradle.properties` (never commit credentials):

```properties
gpr.user=YOUR_GITHUB_USERNAME
gpr.key=YOUR_TOKEN_WITH_READ_PACKAGES
```

Alternatively, set `GITHUB_ACTOR` and `PACKAGES_READ_TOKEN` (or `GITHUB_TOKEN`).
CI passes `PACKAGES_READ_TOKEN`, falling back to `INFRA_GITHUB_TOKEN`. Configure
a token with `read:packages` and access to the `vestyy-app/shared-core` package.
The reusable Gradle workflows in `shared-workflows` must include package authentication.

### Listing visibility

Public `GET /api/listings`, `/api/listings/latest`, `/api/listings/search`,
`/api/listings/{id}/suggestions`, `/api/listings/{id}/publisher-listings`, public
profiles, public store pages and recommendations return only `AVAILABLE`
listings. `GET /api/listings/{id}` returns `AVAILABLE` and `SOLD` listings (other
statuses and unknown IDs return 404), with the existing `liked` and
password-change revocation behavior. Favorite results include `AVAILABLE` and
`SOLD` listings; adding a favorite is blocked on `SOLD`, while removal stays
allowed.

Authenticated `GET /api/listings/mine` returns the current user's listings across
all statuses. `GET /api/listings/pending` returns their `AWAITING_ASSETS`, `PENDING`
and `REJECTED_CONTENT` listings. Both accept `page` (zero based) and `size` (1–100,
default 20) and sort newest first. They never return another user's listings.

### Mark sold and relist

`POST /api/listings/{id}/sold` marks an `AVAILABLE` listing `SOLD` and returns the
listing DTO. `DELETE /api/listings/{id}/sold` relists a `SOLD` listing as
`AVAILABLE` and returns the listing DTO. Both require authentication and use the
existing `canManageListing` rules: personal listings require the owner with no
selected store (`X-Store-Id`); store listings require the matching selected store
and an `OWNER`/`MANAGER` with `MANAGE_LISTINGS`; revoked managers are denied. Both
lock the listing row with `findForUpdateById`. Repeating the target status is an
idempotent 200 no-op with no activity or notification. Other source statuses
return `400 ERR_LISTING_NOT_AVAILABLE`; missing listings keep existing 404
behavior. Real transitions record store activity only for store listings:
`LISTING_SOLD` and `LISTING_RELISTED`.

A real `AVAILABLE -> SOLD` transition also emits one `listing-sold` notification
per distinct recipient with a `PENDING` or `ACCEPTED` offer on the listing. It uses
`NotificationType.LISTING_SOLD`, payload `{ "listingTitle": ... }` and the listing
ID on the notification. Recipients exclude the listing owner and acting user, use
deterministic ordering and are capped at 500; favorite-only users receive none.
Persistence and dispatch stay in the transition transaction, so publisher failure
rolls back status, activity and notifications; repeats and invalid transitions
emit none, and relisting emits no notification (including no `listing-published`).
No email is sent.

Additional guards: `GET /api/listings/{id}` serves `SOLD` detail while public
browse/search/latest/profiles/stores/suggestions/recommendations still exclude
`SOLD`. Favorites include `SOLD`, adding a favorite is blocked on `SOLD` with
`400 ERR_LISTING_NOT_AVAILABLE`, and removal remains allowed. Offer create, update
and accept require the listing to be `AVAILABLE` (otherwise
`400 ERR_LISTING_NOT_AVAILABLE`); refusing an offer and cancelling a pending offer
remain allowed on `SOLD`, and relisting keeps pending offers actionable. Asset
upload/replacement is blocked on `SOLD` with `400 ERR_LISTING_NOT_AVAILABLE`;
listing edit (`PUT`) and delete remain allowed. `ERR_LISTING_NOT_AVAILABLE` is an
API error code used for these invalid transitions and blocked actions.

No Liquibase migration is required (`listings.status` is `VARCHAR(50)`,
notification type is `VARCHAR(128)`, payload JSON), and there are no
infrastructure, `listing-processor-function` or `email-function` changes. Rollout
order: release the shared-core contract (`ListingStatus.SOLD`,
`NotificationType.LISTING_SOLD`, `ListingSoldNotificationPayload`) → deploy
backend → deploy web. The backend declares `com.vestio:vestio-common:2.3.0`;
local coordinated validation uses the sibling checkout via
`./gradlew --include-build ../shared-core ...`.

Post-deploy smoke checklist (user-performed): verify a personal listing owner can
mark an `AVAILABLE` listing sold, see sold detail, repeat the request as a no-op,
have an active offerer receive one `listing-sold` notification and no email
(favorite-only users receive none), and relist to `AVAILABLE`; then verify a store
`MANAGER` listing with the selected `X-Store-Id` can mark sold and relist, records
`LISTING_SOLD`/`LISTING_RELISTED` activity, excludes owner/actor from
notifications, and is denied with missing/mismatched store context or after
revocation.

### Listing search filters

`GET /api/listings/search` accepts multiple `colors`, `cityIds`, `sizeIds`, `conditions` (item states),
and `contactTypes`, using repeated parameters or comma-separated values. For example:
`/api/listings/search?colors=Blue,Red&conditions=GOOD,VERY_GOOD&contactTypes=DELIVERY&contactTypes=PARCEL&sizeIds=<uuid1>,<uuid2>`.
A listing must match at least one value within each selected filter, and all
selected filters must match. Color matching ignores case and surrounding whitespace.
Empty lists impose no restriction. Results remain
unique when multiple colors, cities, sizes or contact types match, including across pages.

### Weighted listing search (PostgreSQL)

Search combines four signals before SQL pagination. Semantic matching is intentionally excluded:

| Signal | Default weight | Definition |
| --- | ---: | --- |
| Exact keywords | 41.18% | All normalized query words appear in the title (1), or across title and description (0.65). |
| Fuzzy text | 29.41% | Minimum `pg_trgm.word_similarity` across query words; title score or 0.65 times the combined text score, whichever is greater. |
| Phonetic | 17.65% | Fraction of query words with overlapping Double Metaphone codes, using the same title preference. |
| Recency | 11.76% | `1 / (1 + ageDays / halfLifeDays)`; default half-life is 30 days and future dates are capped at 1. |

The default weights total 100%. The final score is `0.4118 * exact + 0.2941 * fuzzy + 0.1765 * phonetic + 0.1176 * recency`.
Scores combine rather than forming fixed tiers: a result matching multiple signals can beat one matching only a single signal.
Timestamp and listing ID descending provide deterministic tie-breakers.

A result must qualify on at least one enabled text signal: exact keywords, fuzzy score at least 0.45,
or phonetic score at least 1. Recency never makes unrelated listings eligible. All explicit filters
and AVAILABLE status remain mandatory, and the count query uses the same eligibility rules.
Blank queries keep newest-first browsing. H2 matches substrings in the same ICU-normalized columns; ranking
integration tests run against PostgreSQL rather than emulating its functions in Java.

Weights, thresholds and recency half-life are configurable under `app.listing-search` using
`LISTING_SEARCH_EXACT_WEIGHT`, `LISTING_SEARCH_FUZZY_WEIGHT`, `LISTING_SEARCH_PHONETIC_WEIGHT`,
`LISTING_SEARCH_RECENCY_WEIGHT`, `LISTING_SEARCH_FUZZY_THRESHOLD`,
`LISTING_SEARCH_PHONETIC_THRESHOLD` and `LISTING_SEARCH_RECENCY_HALF_LIFE_DAYS`.
Weights are relative values between 0 and 1, normalized by their sum; defaults are 0.4118/0.2941/0.1765/0.1176 (total 1).
At least one text weight must be positive. Thresholds must be in (0, 1] and the half-life must be positive.

### ICU4J search normalization and persisted fields

`ListingNormalizationService` uses pinned ICU4J 79.1 rules for both listing text and queries:
Unicode NFKC case folding, diacritic removal, Latin accent folding, Arabic tatweel removal,
punctuation/whitespace collapse, and the versioned fashion alias dictionary.
The current dictionary recognizes 248 groups of clothing, footwear, accessories,
Moroccan traditional wear, colors, materials, children’s items, homeware and electronics in English, French, Arabic, Darija and common Moroccan Latin spellings.
Known aliases fold to shared search tokens: `قَـمِيص أَزْرَق`, `chemise bleue` and
`9amija zre9` become `shirt blue`; `sac à dos` and `حقيبة ظهر` become `backpack`.
Unknown words keep their normalized script. Whole-word boundaries and longest-phrase
matching keep `shirtless` intact and distinguish `sac à main` from generic `sac`.
Material phrases such as `en cuir` fold to `leather` so multilingual searches use the
same tokens. `Straße ﬂeur ＴＥＥ` continues to become `strasse fleur tshirt`.

Original `title` and `description` remain unchanged for display. A Spring-managed JPA listener
stores `normalized_title` and `normalized_description` on every insert/update, including saves
outside `ListingService`. The listener overwrites these derived fields from the originals.
API DTOs do not expose or accept the derived fields. The entity also explicitly ignores them
for JSON serialization/deserialization and has no public getters for them. JPA uses field access,
so SQL search can still reference these mapped columns. Native SQL imports must populate them
using the same service; bulk SQL bypasses JPA listeners.

Versioned Liquibase Java custom changes backfill existing rows in batches of 500 using
rules pinned to each migration version. It does not load entities, send events,
or change original text. SQL cannot reproduce the full ICU pipeline, so there is no SQL-only
approximation for existing data. This Java migration requires normal Liquibase execution;
an SQL-only migration export cannot perform its ICU backfill.

PostgreSQL generates the STORED `search_vector` from those two normalized columns (title weight A,
description weight D) and maintains it automatically. Search uses the stored vector for exact
matching and title-only boosts; fuzzy and phonetic functions consume persisted normalized text
directly. Recommendations also compare normalized titles with `pg_trgm.similarity`.
Query text is normalized once in Java and bound as a parameter; it is not repeatedly unaccented in SQL.
H2 uses the same persisted normalization with substring matching, while ranking runs on PostgreSQL.

`pg_trgm` provides fuzzy similarity and `fuzzystrmatch` provides Latin Double Metaphone codes.
Arabic supports exact and fuzzy matching; unsupported phonetic codes do not match each other.
Only the three ICU-input SQL scoring helpers are added. SQL normalization helpers and the
intermediate unaccent-vector migration have been removed from this pending branch. Already
released migrations remain unchanged; vector rollback reuses their original normalization function.

The final vector migration rewrites the listings table and rebuilds its GIN index once; schedule upgrades
appropriately for large datasets. Rollback restores the prior vector before dropping normalized columns.
Changing ICU versions or normalization rules requires a new full backfill and vector refresh so old
and new listings use the same rules.

`ListingSearchRankingFlowIT` covers exact, typo and sound-alike results, accents, Arabic, recency,
filters, counts, pagination, and title/description updates on PostgreSQL 17. Docker is required.
Candidate scoring evaluates text functions on filtered listings; benchmark production query volumes
before increasing search traffic, since the existing full-text index alone cannot accelerate every fuzzy or phonetic path.

### Offer notifications

Creating an offer saves one `offer-sent` notification for the listing owner in
the same transaction. Its shared `OfferSentNotificationPayload` contains `offerId`, numeric
`amount`, `senderId`, `senderName` and `listingTitle`. `listingId` is a notification
field. Names and prices come from persisted backend entities; clients cannot
choose the recipient or sender name. Rejected and duplicate offers do not notify.
The service invokes the shared AppSync publisher directly after save/flush.
A failed send rolls back both the offer and its notification, allowing a retry.

Merge the common feature first and publish `vestio-common:0.9.0` before merging
this backend branch. Its local checks were run against the matching common source.

### Typed notification payloads

`NotificationService.notifyUser` requires `NotificationPayload`, never an arbitrary
map. Shared `OfferSentNotificationPayload` and `ListingNotificationPayload` implement this
interface. Its `toMap(ObjectMapper)` uses the application's injected Jackson mapper,
so payload classes have no manual field-to-map implementations. The persisted
notification and frontend JSON shapes stay unchanged.

## UTC timestamps

All persisted audit timestamps and notification/event timestamps use `Instant`. APIs and AppSync events emit ISO 8601 UTC timestamps ending in `Z`; the frontend converts them to the browser timezone for display. Calendar dates must remain date-only. Hibernate JDBC and container JVM defaults use UTC.

Release `vestio-common:0.9.0` before building these consumers. The initial Liquibase changelogs create all audit timestamp columns as `TIMESTAMP WITH TIME ZONE` from the start; no legacy timezone conversion or migration setting is required. Initialize the backend database before starting the image optimizer Lambda.

## Chats and messages

`Chat` links an offer and its listing to the owner and buyer. Each chat requires a unique `offer_id`; a composite foreign key enforces that the offer belongs to the same listing and buyer. Each listing/buyer pair has one chat; the owner must match the listing's seller and must differ from the buyer. `Message` links a chat to its sender and nonblank text content. System messages use `system = true`, a `systemType` enum and JSON `params`; sender and content may be omitted. The initial type is `OFFER_ACCEPTED` (`offer-accepted` in JSON), requiring a positive numeric `amount`, a three-letter uppercase `currency`, and string `ownerName`, `buyerName` and `listingTitle`. Regular messages require a participant sender and text, with no system metadata. JPA validates these rules and that any supplied sender is one of the chat's two participants. Both entities use generated UUIDs and UTC `Instant` creation timestamps. Changelog 011 creates chats and their ownership constraints; changelog 012 creates messages and an index for chronological chat history. Deleting an offer, listing or participant deletes the related chats and messages. The offer/listing foreign keys use `ON DELETE CASCADE` and `ON UPDATE CASCADE`, so changing referenced IDs updates chat references. Listing collections and offer listing references cascade too, allowing listing ID changes without broken references. Cascades apply to foreign-key IDs, not snapshots in message JSON or edits to unrelated parent fields. The listing-ID cascade regression runs on PostgreSQL because H2 rejects the overlapping composite cascade paths.

### Accept an offer

`PUT /api/listings/{listingId}/offers/{offerId}/accept` requires authentication as the listing owner and has no request body. It returns the accepted `OfferDto` (HTTP 200). Acceptance creates or reuses the listing/buyer chat, saves an `offer-accepted` system message with no sender or rendered text, and sends an `offer-accepted` notification to the buyer through the existing notification publisher. The notification and system message share `offerId`, `chatId`, numeric `amount`, `currency`, `ownerName`, `buyerName` and `listingTitle`. All names and offer details come from persisted records. `app.currency` defaults to `MAD` and can be overridden with `APP_CURRENCY`.

The listing is locked during acceptance so repeated or concurrent requests do not duplicate the chat, system message or notification. Requests from the buyer or another user receive HTTP 401; mismatched listing/offer IDs receive HTTP 404. Notification publication failures roll back the offer status and all new database records, allowing a retry. Notification publication uses the existing send-before-commit flow: an event can still be delivered before a later database commit failure. There is no outbox. Publish `vestio-common:0.9.0` before building this backend update.

`PUT /api/listings/{listingId}/offers/{offerId}/refuse` lets the listing owner mark a pending offer `REFUSED`; it returns the updated `OfferDto` (HTTP 200). Repeating the same decision is safe. Accepted and refused offers cannot switch to the other decision, or be edited/cancelled by the buyer (`ERR_OFFER_NOT_PENDING`). Both decisions take the listing lock, so concurrent Accept/Refuse requests produce one final outcome. The frontend shows Accept and Refuse only for pending received offers and displays the resulting status after refreshing.

### Chat API

All `/api/chats` endpoints require authentication. Only the owner and buyer can access their chat; missing chats and nonparticipant requests return HTTP 404. Chat creation remains part of offer acceptance. Responses use DTOs with participant IDs and display names, without user emails or JPA entity graphs.

| Method | Endpoint | Response |
| --- | --- | --- |
| GET | `/api/chats?page=0&size=20` | Paginated chats for the authenticated user |
| GET | `/api/chats/{id}` | Chat, listing, offer and participant details |
| GET | `/api/chats/{id}/messages?page=0&size=20` | Paginated regular and system messages |
| POST | `/api/chats/{id}/messages` | New regular message (HTTP 201) |

Pages contain `items`, `page`, `size`, `totalElements` and `totalPages`. Chat DTOs include a nullable `listingCoverAssetKey` (the first image in the listing’s ordered asset keys), retrieved alongside the summary without loading the image collection per chat. List and detail summaries use scalar projections for chat, listing, participant and latest-message fields; they do not hydrate those managed entities. Image-less listings return null; replacing or reordering listing images updates the cover on the next read. They also include an embedded `lastMessage` (`MessageDto`, or null when empty), including system messages. Chats sort by the latest message timestamp descending, falling back to chat creation time when empty, then by chat ID descending. Message history sorts by message `createdAt` and then message ID descending. Equal message timestamps select the greatest message ID as the preview. The database query retrieves each chat and its preview together before pagination. Page numbers start at zero; size is 1–100. Send requests contain only `{ "content": "Hello" }`, with nonblank text up to 4,000 characters. Unknown fields, including sender and system metadata, are ignored. The service derives the sender from authentication, verifies membership and appends the message without explicitly locking the chat row. User messages always have `system: false`, `systemType: null` and `params: null`. All timestamps are ISO 8601 UTC. Regular messages and offer-accepted system messages publish a typed `ChatEvent` to `/chat/{ownerId}` and `/chat/{buyerId}` after the database transaction commits. Event ID equals message ID; the payload has the same fields as `MessageDto`, including the wire value of `systemType`. Rolled-back messages never publish. Chat transport failures are logged without failing an already committed send, and each participant is attempted independently. There is no durable chat delivery queue; clients reload persisted history on reconnect or focus.

### Profile images

Authenticated `POST /api/profile/image` accepts one multipart `image` (JPEG, PNG,
or WebP, up to the configured 10 MB image limit). The backend checks the file
extension, MIME type and signature, then writes the bytes directly to the
existing assets bucket under `users/{userId}/profile/{randomUuid}.{extension}`.
It stores and returns `profileImageKey` as `{userId}/profile/{randomUuid}.{extension}`
without the `users/` prefix. The frontend adds the asset prefix when building URLs. No SQS message or optimizer
job is generated. The user ID comes from authentication; normal profile updates
cannot assign image keys.

A committed replacement removes the previous image. A rolled-back update removes
the newly uploaded image and retains the previous one. Cleanup failures are
logged without failing an already committed update. The storage bucket policy
must allow public reads of these specific profile-image keys for avatar display.
The users domain changelog includes the profile-image column; new image keys are stored
in relative form and require no legacy data rewrite. For release, deploy the prepared storage policy before enabling public avatar URLs.


### Database changelog organization

`src/main/resources/db/changelog/db.changelog-master.yaml` includes domain schemas in dependency order:
catalog → users and preferences → listings, collections, favorites and search → offers → messaging → notifications.
Domain files live under `db/changelog/domains/`. Listing search remains a separate PostgreSQL-only changeset
inside the listings domain. Future changes to an executed schema should use new changesets.


### Listing read responses

`GET /api/listings`, `/api/listings/latest`, `/api/listings/search`,
`/api/listings/favorites`, `/api/listings/pending`, and `/api/listings/mine`
return our `PaginatedResult<ListingSummaryDto>` DTO using
`{items, page, size, totalElements, totalPages}`. All accept zero-based `page`
(default 0) and `size` (default 20, range 1–100). `/mine` also accepts an optional
`status`, applied before pagination, so the profile can request only listings in a
specific status. `/favorites` accepts an optional comma-separated `listingIds`
filter (up to 100 UUIDs) for checking saved state only for visible cards.

`GET /api/offers/sent` and `/api/offers/received` use the same page envelope and
parameters, scoped to the authenticated user. Offers sort by `createdAt` descending,
then ID descending. Empty and out-of-range pages still report the filtered total;
the frontend returns to the last available page after removals.
Summaries include card fields, seller display fields, category name, a description preview capped
at 160 characters, colors, city/size names, and one nullable `coverAssetKey` (asset position zero).
They omit the full description, asset list, contact types, quantity, and category/city/size IDs.
`GET /api/listings/{id}` and listing mutation responses continue returning the full `ListingDto`.

Summary queries use scalar DTO projections and bounded scalar collection queries instead of loading
listing entities. A nonempty page uses five SQL queries including the filtered
count, excluding optional category-tree expansion. Authenticated lists also resolve
the current user. Collection enrichment is limited to the requested page.

`GET /api/listings/{id}/suggestions` and `/api/listings/{id}/publisher-listings`
are public and use the same `PaginatedResult<ListingSummaryDto>` response. Their
zero-based `page` defaults to 0; `size` defaults to 4 and accepts 1–24. An unavailable
or missing source listing returns 404. Candidates must be `AVAILABLE` and exclude
the source listing.

Suggestions prioritize (1) similar title + exact category + a shared city,
(2) similar title + exact category elsewhere, (3) exact category + a shared city,
(4) exact category elsewhere, then (5) shared city in another category.
Each tier sorts by normalized title trigram similarity descending, then creation
time and ID descending. There is no unrelated global fallback.

A strong title match starts at `0.30` (inclusive). This is an initial calibration
against the 24 public listings available on 2026-12-07: the strongest related
same-category pairs scored approximately 0.316, 0.322 and 0.467, while the largest
cross-category incidental match scored approximately 0.231. This small sample is
not a labeled relevance benchmark. Set `LISTING_SUGGESTIONS_TITLE_SIMILARITY_THRESHOLD`
to tune the threshold; values must be finite and between 0 and 1.
PostgreSQL uses `pg_trgm` through `listing_title_similarity`. The migration enables
the extension and adds an available-publisher index. Recommendations require
PostgreSQL; there is no Java implementation or H2 alias.

Suggestions include at most **two listings per publisher across all pages**.
Spring Data `@Query` uses Hibernate's JPQL dialect with derived roots and
`row_number() over (partition by publisher)` to choose each publisher's best two
before pagination and counting. Filtering after fetching a page would create
short pages and incorrect totals, so both the card and count queries apply the
same database cap. The count shares only the candidate eligibility filters and sums
`min(matching listings, 2)` per publisher, skipping title scoring, sorting and
window functions. Card fields are projected directly and only that page's
collections are enriched. MapStruct's `ListingSummaryMapper` and the shared
`PaginationMapper` produce the response. Nonempty pages require at most six SQL
queries, including source visibility, the card page, its count, and three bounded
collection queries.

Publisher results contain all that publisher's other available listings, newest
first, without the suggestions-only two-item cap. The frontend hides an empty publisher block and independently loads more
pages in either section. Notification history also uses `PaginatedResult`; its
unread count comes from the existing `/api/notifications/unread-count` endpoint.

`ListingRecommendationsFlowIT` runs recommendation HTTP, multilingual ranking,
publisher-cap and pagination tests against a PostgreSQL 17 Testcontainers database.
This exercises the actual `pg_trgm` implementation and Liquibase migration instead
of emulating PostgreSQL behavior in H2. Docker is required for these tests; they
skip when Docker is unavailable. Other backend tests retain their H2 configuration.

### Email confirmation API and schema

`POST /api/auth/signup` creates an unverified user and emails a PIN after commit.
If Cognito already has that email but neither its subject UUID nor its email is
linked to a local user, signup deletes the orphan by its canonical Cognito username
and retries once. Existing local accounts remain duplicate-signup errors.
Signup and orphan cleanup share the database signup-allocation lock, preventing a
concurrent signup's uncommitted identity from being mistaken for an orphan.

On login, a missing local user triggers Cognito password verification first. Only
successful, complete authentication can remove a Cognito-only identity. Login then
returns the usual `401 ERR_UNAUTHORIZED` without tokens; the user must sign up again.
Invalid passwords, unconfirmed identities, and incomplete authentication challenges
do not trigger deletion. Reconciliation failures return `503`, and an identity
linked to any local user by subject or case-insensitive email is never deleted.

`POST /api/auth/confirm-email` accepts `{ "email": "...", "pin": "123456" }`.
`POST /api/auth/resend-confirmation` accepts `{ "email": "..." }`.
PINs expire after 10 minutes, allow five guesses, and can be resent after 60 seconds.
Only the latest PIN is accepted. PINs are stored as keyed hashes and all rows for
that user are deleted on activation. Confirmation also confirms the Cognito account
and marks its email verified; login is blocked until verification completes.
The profile's `emailVerified` field is read-only, and profile updates cannot change
the login email. Delivery failures are logged without PINs; users can request a resend.

The original `db/changelog/domains/users.yaml` was rewritten, as requested, with
`users.email_verified` and `pins`. This is a fresh-schema baseline,
not an upgrade migration: databases that already applied `create-users-domain`
need a separate migration (or an intentional reset) before this version runs.
Cognito automatic verification and email recovery are disabled; all application
email is requested by the backend and delivered by the email Lambda through Resend.
Deploy the matching Cognito configuration and scoped IAM permissions from aws-infra
before enabling this flow. Configure `EMAIL_LAMBDA_FUNCTION_NAME` and `EMAIL_ENABLED` in the backend, and the Resend secret and sender in the email Lambda
for actual mail delivery. Terraform changes are prepared only, not applied.

### Password reset and shared PIN purposes

`POST /api/auth/forgot-password` accepts `{ "email": "..." }`. Unknown addresses
return HTTP 400 with `ERR_EMAIL_NOT_FOUND` and "Your email wasn't found." The web
request/reset forms translate this code and display it inline. Existing unverified
or throttled accounts retain the generic success response. A verified account
receives a reset PIN through Resend after the request commits.
`POST /api/auth/reset-password` accepts `{ "email": "...", "pin": "123456",
"newPassword": "..." }`. Passwords require 12–256 characters, uppercase,
lowercase, a digit, and a symbol, with no whitespace; Cognito also enforces its
configured policy and any password history.

The original users changelog now defines one `pins` table. `purpose` is stored as
`ACCOUNT_ACTIVATION` or `PASSWORD_RESET`, and the lookup index covers user,
purpose, and creation time. Both flows use keyed PIN hashes, 10-minute expiry,
and a five-attempt limit. Only the latest PIN for the requested purpose works.
A successful operation deletes that user's PINs for its own purpose. Password
reset requests for existing accounts are silently throttled for one minute. PIN and password validation values are redacted from errors.

Reset and password-changed emails use the common HTML layout with plain-text
fallbacks. The backend calls Cognito `AdminSetUserPassword` with a permanent
password and then `AdminUserGlobalSignOut`; it never invokes Cognito's email
recovery API. `users.password_changed_at` also fences old JWT sessions on protected
HTTP endpoints, using `auth_time` (or `iat` when absent) so refreshed old sessions
cannot regain access. New sessions created in the same timestamp second may need
to sign in again in the next second because Cognito timestamps have second precision.
External real-time services must independently enforce token expiry/revocation.

As requested, this updates the existing schema baseline rather than adding an
upgrade migration. An existing database needs an intentional migration or reset
for the table rename, purpose column, and password-change timestamp. Apply the
matching scoped IAM permissions in aws-infra before deploying the feature.

## Refused listing content

Image moderation can set the shared `ListingStatus.REJECTED_CONTENT` status.
The owner's `/api/listings/pending` and `/api/listings/mine` collections include
refused listings, while public browsing and details continue to exclude them.
Replacing photos returns the listing to `AWAITING_ASSETS` for another check.
This change requires common `0.9.0`, following the checked `0.8.0` release.
Publish common before building this branch and deploy the backend before the
Lambda begins writing the new status. The existing string status column needs no migration.

## Delete the signed-in account

`DELETE /api/profile` requires authentication and returns `204 No Content`. There is no
user ID parameter: the account is resolved from the authenticated subject. It removes
the user's listings first, then the account. Existing database foreign-key cascades
remove preferences, PINs, favorites, offers, chats, messages and notifications. Other
accounts and their listings remain. Previously issued JWTs for a deleted account are
rejected with `401` on protected endpoints.

The same transaction calls Cognito `AdminDeleteUser` with the local account UUID
(Cognito subject), never a caller-supplied email or ID. The backend role needs
`cognito-idp:AdminDeleteUser` on its environment's user pool before deployment. A Cognito
failure returns `503` and rolls back database deletion. An already absent Cognito
identity is treated as success, allowing retries after a partial cross-service failure.
Cognito and the database do not share a distributed transaction: a database commit
failure after remote deletion can leave a local account awaiting a retry.

After commit, the backend removes S3 objects under `users/<user-id>/` and each deleted
listing's `listings/<listing-id>/` prefix, including originals and optimized photos.
Cleanup failures are logged with the affected UUID and do not undo account deletion.
There is no durable cleanup queue; operators must retry those prefixes after a failure.
In-flight optimizer jobs may also need reconciliation if they write after cleanup.
The frontend must clear its session after a successful deletion.

### Public seller profiles

`GET /api/users/{id}` is public and returns only `id`, `firstName`, `lastName`, `profileImageKey`, and `joinedAt` (account creation time). The name and photo match the public identity shown on listing cards. `GET /api/users/{id}/listings?page=0&size=20` returns a paginated listing summary envelope with only that seller's `AVAILABLE` listings, ordered by creation date and ID descending. Page must be nonnegative; size is 1–100. Unknown users return 404. Neither endpoint exposes private account fields or unpublished listings.

## Shared API exception dependency

API exceptions come from `com.vestio:vestio-common:1.0.0` (`com.vestio.common.error`).
`HttpExceptionHandler`, `ErrorResponse`, the application's `ErrorCode` enum and
direct exception construction remain in this backend. The handler maps numeric shared exception
statuses to Spring responses and retains the existing JSON contract.

Publish common 1.0.0 before building or deploying this backend independently.
For coordinated development from sibling checkouts, run
`./gradlew test --include-build ../shared-core`; Gradle uses the local common sources
without publishing or replacing a released package.

### Versioned listing normalization migrations

There is one `ListingNormalizationService` and one `BackfillListingSearchText`
implementation. Version numbers belong to migration and dictionary snapshot files.
The application reads `search/listing-search-aliases.tsv`. Each migration selects a
snapshot with its `aliasesResource` parameter, using the same ICU algorithm.

- V1 retains the original T-shirt-only dictionary. The small `NormalizeListingSearchText`
  entry point preserves the class reference in the already-applied original changeset;
  it delegates all work to the generic backfill with the V1 snapshot.
- `listing-search-normalization-v2.yaml` selects `listing-search-aliases-v2.tsv`.
  Its rollback selects V1. The exact checksum from the previous Java-class entry point
  is accepted for databases where that changeset already ran.
- `listing-search-normalization-v3.yaml` selects the expanded
  `listing-search-aliases-v3.tsv`. Its rollback selects V2.

Future dictionary changes update the application TSV and add a snapshot plus a new
migration file. Java class names stay unchanged. Existing changeset IDs and dictionary
snapshots stay available. Deployment applies the backfill before serving new searches;
PostgreSQL refreshes generated search vectors automatically. Original titles,
descriptions, listing IDs and timestamps are preserved.

## Store invitations

Adding a store member creates an invitation; no permission is granted until the verified recipient accepts it. `POST /api/account/stores/{id}/invitations` accepts an email and `MANAGER` role, including email addresses with no account. Only owners can change store details or upload profile/cover pictures; managers retain listing, conversation, and team management. Existing Editor memberships and invitations are migrated to Manager. The legacy `POST .../members` route has the same invitation semantics. Pending invitations are listed through `GET .../invitations`. Existing members can be updated using `PUT .../members/{userId}`; this endpoint never creates membership.

Recipients use `GET /api/account/store-invitations` and `POST /api/account/store-invitations/{id}/response` with `ACCEPTED` or `DECLINED`. The authenticated, verified email must match. Responses and membership creation commit atomically; opposing repeated responses conflict. Store deletion removes its invitations. There is no expiration or cancellation state.

The backend emits the shared `StoreInvitationCreatedEvent` event after saving the invitation. After commit, the existing email Lambda receives either `store-invitation` or `store-invitation-signup`. Existing users also receive a persisted realtime notification; account activation delivers pending invitation notifications to newly registered recipients. Delivery uses the existing email Lambda asynchronous invocation and notification publisher; there is no new outbox.

Use the published `vestio-common:2.3.0` from `shared-core` when building/deploying the backend in isolation. For this multi-repository workspace, validate both sources using `./gradlew --include-build ../shared-core test`. Deploy the email-function templates alongside the backend change.

Acceptance notifications are delivered only to the invitation’s original sender, including when a manager sent it. The accepting user and other store members receive no acceptance notification.

## Category catalog

Categories store globally unique English snake_case `code` values and English
kebab-case URL `slug` segments, with sibling/root slug uniqueness. Display names
and descriptions are no longer database columns. `/api/categories` returns
`id`, `code`, `slug`, `image`, `parentId`, `sizeGroup` and `subCategories`. Listing
responses use `categoryCode` (details also include `categorySlug`) instead of
`categoryName`. Category UUIDs remain the listing/profile write contract.

The append-only Liquibase changeset `category-english-codes-and-slugs`, authored
by `youssef`, maps reviewed UUIDs, preserves existing images/relationships, and
seeds 53 active categories including Beauty. Missing referenced size groups are
created, while existing groups are preserved. Existing legacy accessories
branches are mapped without deletion; they are never recreated in fresh
catalogs. Unknown IDs or nonempty descriptions halt for review before migration.
The old category merge section of `initial_data.sql` is retired; this script now
seeds only sizes, size groups and cities. Category changes belong in Liquibase.

The frontend owns FR/EN/AR labels and legacy URL aliases in
`web-app/src/i18n/categories.json`; listing-agent references read `code`/`slug`.
Coordinate deployments: the old backend cannot run after the name column is
dropped. Production access/execution follows `database-agent/AGENTS.md` and the
exact reviewed change packet. This source change does not imply a live migration.

Rollback restores reviewed legacy labels (falling back to the English code for
newly created categories) and nullable descriptions, retaining all category rows
and relationships. It does not remove Beauty or other seeded rows, and cannot
recover custom descriptions; the forward precondition rejects nonempty ones.

Run catalog migration/HTTP checks with Java 25:

```bash
./gradlew --include-build ../shared-core test --tests '*CategoryControllerTest' --tests '*ListingServiceIT'
```

Category HTTP and listing-service tests exercise the application contract with
the current schema. Dedicated database/schema/migration suites are not maintained;
see `TESTING_GUIDE.md` for the retained test scope.

## Notification badge reads

Authenticated `GET /api/notifications/unread-offers` returns an array of
`{id, offerId}` references for the current user's unread `OFFER_SENT` notifications.
It queries only matching notifications and omits full notification payloads. The
web client uses these references for an exact badge count and to mark visible
offers read, without walking general unread history. Existing history and unread
count endpoints remain unchanged. Deploy this backend endpoint before the web
consumer. This describes local source, not a verified deployment.

## Reduced explicit locking

Chat message sends use the existing participant/store-scoped read lookup and insert
messages independently, without `SELECT FOR UPDATE` on the chat. Removing a favorite
uses a normal listing lookup and deletes only the caller's favorite; favorite
creation retains serialization for its existence check and unique pair. Tour
completion uses conditional updates of the selected completion timestamp, preserving
its first completion and the Pro-account guard without a preceding locked entity
read. Database writes still acquire their normal transactional locks. Offer, listing
mutation, store/team, account deletion and signup/orphan-cleanup safeguards remain.
These are local implementation changes, not a verified production rollout.

## Local catalog caches

Category trees are cached at `CatalogService.getAllCategories()` so HTTP and internal
callers share the `categories` cache. Descendant expansion for listing search uses
the `categoryDescendants` cache keyed by the selected category UUID, including the
selected category itself. Exact-category and unrestricted searches bypass descendant
caching; unknown IDs keep their existing no-match behavior. Cached ID sets are
immutable and concurrent misses for the same key share one load.

Cities and size-group DTO lists are cached at `CatalogService.getAllCities()`
and `getAllSizes()` using the `cities` and `sizes` caches. HTTP controllers
delegate to those services without caching ResponseEntity wrappers.

All four caches use the existing instance-local Caffeine policy: 24 hours after write,
maximum 100 entries per cache, cleared on process restart. There is no Valkey, Redis
or infrastructure change. Category changes made directly in the database require
evicting both caches on every running instance or restarting those instances for
immediate visibility; city or size edits likewise require their relevant caches
to be evicted on each instance (or instance restarts). Otherwise entries expire
normally. No automatic invalidation
or administration endpoint is introduced. These changes describe local source.

## Summary projections and streaming multipart uploads

Sent and personal/store received-offer lists select only their response fields,
constructing `OfferSummaryDto` directly through its scalar projection constructor.
A single additional query loads delivery options for the current page's listings;
listing colors, cities, sizes, descriptions and full image collections are not
hydrated. Chat list/detail summaries select scalar participant, cover and latest
message fields, preserving store access rules, latest-message ties, counts and
response formats. Write paths continue to use managed entities.

Listing, user-profile and store-picture multipart uploads stream from the request's
temporary multipart storage into the synchronous S3 client, with their known
content lengths. Each SDK attempt opens a fresh stream from the beginning; the
previous stream is closed on retry and the current one is closed on success or
failure. No `MultipartFile.getBytes()` or full-size request-body byte-array copy is
used by these upload paths. Profile/store signature validation reads only the first
12 bytes before uploading the full original. Existing size/type validation, keys,
image-processing queue publication and transaction behavior are preserved. This
reduces application heap copies; it does not bypass servlet multipart parsing or
its temporary storage. This describes local source, not a verified deployment.

## Inline favorite status

Listing detail and summary responses include read-only `liked`. Authenticated
viewers get a scalar `EXISTS` against their favorites in the same listing query;
guests get false. This applies to browse/latest/search, recommendations, publisher,
public profile/store and personal summary pages. The query also checks the viewer's
password-change session revocation without loading favorites or adding a per-card
query. Client writes cannot set `liked`.

Frontend public listing reads forward optional authentication, omit store context
and disable shared fetch caching. Cards and detail use the returned flag, with local
updates after save/unsave. Only the Favorites page calls the existing paginated
`GET /api/listings/favorites`; there is no separate status endpoint. Deploy backend
before web. This describes local source, not verified deployment.
