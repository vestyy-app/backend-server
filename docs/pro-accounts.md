# Personal accounts, Pro creation capability, and store permissions

Every authenticated user can use a personal identity. `accountType: PRO` grants
store creation; it does not require store selection and is not a paid subscription.
Pro users can publish personal listings, browse and buy without creating a store.
Pro users can own multiple stores. Regular and Pro users can manage multiple
stores owned by others.

## Store permissions

`Permission` is a resource-scoped grant with `user`, `resourceType`, `resourceId`,
and `type`. Currently `ResourceType` supports `STORE`, and `PermissionType`
supports `OWNER`, `MANAGER`, and `EDITOR`. The `permissions` table is unique by
`(resource_type, resource_id, user_id)`, so each user has one permission type on
a given resource.

Store creation records an `OWNER` grant; adding a manager records a `MANAGER`
grant for the same store resource. Editors receive an `EDITOR` grant. `stores.owner_id` remains authoritative for
ownership, so an unrelated `OWNER` grant cannot invent or transfer ownership.
`PermissionService` reads the current grant type and applies store capabilities.
Owners cannot be removed through member APIs.

The resource reference is a typed UUID rather than a store association. Resource
services delete their grants when deleting a resource, including stores removed
through owner account deletion. Deleting a user cascades their own grants.

| Action | Owner | Manager | Editor |
| --- | --- | --- | --- |
| Select and view store | Yes | Yes | Yes |
| Edit store details and pictures | Yes | Yes | No |
| Create store listings | Yes | Yes | Yes |
| Update/delete listings and upload images | Any store listing | Any store listing | Own creations only |
| Handle store offers and conversations | Yes | Yes | No |
| Add/remove managers and editors | Yes | Yes | No |
| Delete store | Yes | No | No |

`@ProRequired` protects store creation. `@CanManageStore` authenticates and checks
the target path store (or selected store) against the required capability.
`@StoreOwner` authenticates and restricts an operation to the actual store owner.
These annotations work as standalone endpoint policies. StoreService operations
are reached through these controllers and do not repeat their authorization checks.
Listing, offer and chat services retain their distinct operation and creator checks.
Manager/editor grants never require Pro status.

`AddManagerRequest` lives in the store DTO package and accepts an email plus
`type: MANAGER | EDITOR` (default `MANAGER`). Reassigning an existing member updates
their permission type. Ownership cannot be assigned or removed using team APIs.
Editors must match the listing creator for updates, deletes and image changes;
creator attribution does not grant access after their store permission is revoked.
Denied listing operations return 403 without invalidating the authentication session.

## API and identity selection

Authenticated store administration uses `/api/account/stores`. The previous
`/api/pro/stores` route remains an alias. Public store pages continue using
`/api/stores/{slug}` and `/api/stores/{slug}/listings`.

| Endpoint | Requirement |
| --- | --- |
| `GET /api/account/stores` | Authenticated; returns owned and managed stores with `role` |
| `POST /api/account/stores` | Pro; creates store owned by authenticated user |
| `GET /api/account/stores/current` | Accessible store selected with `X-Store-Id` |
| `PUT /api/account/stores/{id}` | Owner or manager of target store |
| `POST /api/account/stores/{id}/images/{profile\|cover}` | Owner or manager of target store |
| `GET /api/account/stores/{id}/members` | Owner or manager |
| `POST /api/account/stores/{id}/members` | Owner or manager; body `{ "email": "member@example.com", "type": "EDITOR" }` |
| `DELETE /api/account/stores/{id}/members/{userId}` | Owner or manager; removes member |
| `DELETE /api/account/stores/{id}` | Owner; cleans store and listing assets after commit |

Cognito login/refresh contracts are unchanged. No additional authentication tokens
or role claims are issued. Account type, ownership and store permissions are authoritative
in the database, so store permissions are not retained in a JWT.

Omit `X-Store-Id` to act personally, including Pro users. Include it to act for a
store; the interceptor validates a single canonical UUID and owner/manager access.
Malformed, duplicate, missing-required or inaccessible selections return 403.
Missing authentication returns 401. Store-only endpoints explicitly opt into
`@AuthRequired(storeRequired = true)`; `@ProRequired` is used for creation only.
Path-based store administration additionally authorizes the target store ID.

The frontend stores a verified selection in an HttpOnly cookie and forwards it
as `X-Store-Id`. Login starts personally and login/logout clear store selection;
refresh retains it. Visiting the switcher preserves the existing selection until
the user chooses another identity. It displays Personal account plus accessible
stores and roles; only eligible Pro users see Create store. A full navigation on
switch clears identity-specific client state. Profile and notification requests
omit store context so a revoked selection cannot block account recovery.

## Listings, offers and conversations

Listings store only `user_id` and optional `store_id`. `user_id` is the creator;
with no store it is also the personal seller. With a store, the store is the seller
and its owner is derived from `stores.owner_id`. Creation sets `user_id` from the
authenticated user, including managers. Both detail and summary responses return
`userId` and `storeId`. Neither identifier can be overridden through update payloads.
A manager's creator ID does not grant personal ownership: listing mutations still
require the selected store and current store permissions.

Personal listings, profiles, offers and publisher recommendations explicitly filter
out store listings. Account deletion removes personal listings before deleting the
user; the creator FK uses `SET NULL` to preserve listings of stores they only manage.
The store owner remains authoritative even after the creator account is removed.
Chat creation validates its seller against the derived listing owner, and chats
reference the listing directly without a duplicate owner column on listings.
Store pictures and image-processing jobs retain the owner's asset namespace and
recipient identity, even when a manager performs the upload.

Received offers are scoped to the selected personal/store identity. Owners and
managers cannot bid on their own store's listings. Accepted offers create chats
against the derived listing owner; the chat references `listings.id` directly.
Personal chat lists include purchases and personal sales. Store chat lists include
that store's sales only. Read/send endpoints enforce the same context and fresh
permission checks. The sender is the acting user; the public seller stays the store.

Realtime channels remain private per Cognito user; no infrastructure changes or
shared store subscriptions are needed. After commit, chat events go to the buyer,
owner and currently assigned managers. Removed managers receive no subsequent
chat events and cannot use their old store selection. Incoming offer notifications
are copied to the current team. Removing a manager deletes their copied store
offer notifications; it preserves the owner's copy and store records.

Released domain changelogs retain their migration identities and search objects.
`store-publishers.yaml` adds the store reference, makes creator attribution nullable,
and updates chat/listing references without recreating existing tables.
`user-account-type.yaml` adds Pro status, while `stores.yaml` includes store settings
and activity history. Resource grants have their own `permissions.yaml` changelog.
There are no duplicate listing owner/creator columns.
