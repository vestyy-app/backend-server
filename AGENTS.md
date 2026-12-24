# Backend agent context

Read `../AGENTS.md` for the cross-repository sync when working in the combined
Vestyy workspace. This repository uses Java 25, Spring Boot and Liquibase.

- Read `README.md`, `docs/pro-accounts.md` and `TESTING_GUIDE.md` for auth,
  store permissions, migrations and test organization.
- Store roles are Owner and Manager. Only owners change store details/pictures
  or delete stores. Team additions are invitations; verified acceptance creates
  the Manager grant. Preserve personal/store isolation and immediate revocation.
- Keep authorization in endpoint policies and the relevant listing/offer/chat
  operation checks. Store ownership comes from `stores.owner_id`, never creator
  attribution or an unrelated resource grant.
- Preserve released Liquibase changeset identities and migration snapshots.
  Add upgrade migrations instead of rewriting applied history.
- Auth recovery must never delete a Cognito identity linked by local subject or
  case-insensitive email. Preserve the shared signup lock and bounded retry.
- Common API exceptions and invitation contracts live in `shared-core`.
  This backend declares common 2.2.0. With sibling sources available, use
  `./gradlew --include-build ../shared-core test` and relevant `--tests` filters.
  Use `./gradlew check` for the full static/format/test gate. Report Docker-based
  PostgreSQL test skips rather than treating them as executed coverage.
- Update the workspace sync and affected guides when changing shared behavior.
- Docker includes checksum-pinned OpenTelemetry Java agent 2.34.0, enabled by
  default, with traces, application metrics and logs exported over OTLP as
  `vestyy-backend`. Infrastructure points it to host Alloy; Grafana
  credentials stay on the host. Preserve incoming W3C context, parent-based
  sampling and request-ID logging. See README's OpenTelemetry section.
  The image enables Micrometer and Actuator registry instrumentation to send
  Spring Boot metrics through that same agent. The agent owns tracing/MDC;
  do not add a second tracing SDK/exporter alongside it.
  Request MDC scopes `requestId`, validated `userId` and authorized `storeId` to
  synchronous handling, clearing/restoring them on every exit. Keep agent-owned
  `trace_id`/`span_id` intact and restrict exported MDC to these approved keys.
  Console/file logs use `%d{HH:mm:ss} [%X{requestId}] [%X{userId}] %-5level %msg%n`;
  store and trace/span context remain structured OTLP fields.
  HTTP message bodies omit duplicate request/user/store IDs; keep the IDs in MDC
  and exported metadata.

- Category identifiers are English `code`/`slug`, not translated names. Append-only
  `category-codes.yaml` is authored by `youssef`, preserves existing IDs/links and
  adds missing catalog rows. Keep `web-app/src/i18n/categories.json` and the
  listing/database agent guides aligned. Do not apply it to production without
  the exact database-agent review/approval workflow. `CatalogService.getAllCategories`
  sets `subCategories` to an array on every node (empty for leaves), never `null`.

- Keep controller, service and business-flow tests, plus focused security coverage.
  Dedicated logger/telemetry test suites are omitted at the user's request.
  Put listing validation scenarios in `ListingServiceIT` and HTTP boundary checks
  in `ListingControllerTest`, rather than standalone validator suites. Do not add
  standalone database persistence, schema or migration test suites; those were
  removed at the user's request.

- Use explicit Java types for local variables, loop variables and resources.
  Do not use `var`; retain normal instance/local scope unless shared static state
  is independently required.

- Catalog tree, descendant, city and size-group caches live at `CatalogService`
  boundaries and use the existing 24-hour instance-local Caffeine policy. City/size
  controllers must not cache ResponseEntity wrappers under those same keys.
  Direct database catalog edits require relevant cache eviction on each instance
  or instance restarts for immediate visibility. Keep fixture caches isolated.

- Offer refusal emits `offer-refused` to the offer's buyer with the shared typed payload. Keep refusal idempotent and publication failure transactional. Store invitation acceptance/refusal notify the original inviter, including Manager inviters; acceptance does not notify the recipient again.

- Store-member removal publishes `store-member-removed` transactionally to the removed user; repeats are silent and failed publication restores membership. Keep store owner removal forbidden and old incoming store-offer notifications purged.
- Offers retain refused history. Only one pending/accepted offer per buyer/listing is active. Preserve listing-row serialization and the `offers-allow-refused-history` changeset appended in `offers.yaml`; never restore unconditional `(user_id, listing_id)` uniqueness. PostgreSQL offer creation flows run through `PostgresOfferCreationFlowIT` when Docker is available.
