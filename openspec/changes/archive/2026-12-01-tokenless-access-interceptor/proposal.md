## Why

Every route that declares roles is rejected with `401` by `HttpAccessManager` unless the request carries a
Keycloak bearer token. Some machine senders cannot do OAuth at all: in the elite-server, a customer's internal
tools (ILL) must push values to `POST /opcua/values/bulk` and `POST /opcua/heartbeats/bulk` and can only send a
pre-shared secret (the logger token of their logger configuration). The library offers no way for a consuming
server to accept such a request: the existing `UserAccessInterceptor` is only called once a readable bearer token
exists, and opening the route with `RoleBuilder.open()` is unsafe, because the access manager still copies the
claims of an **unverified** bearer token into the context on an open route - a forged JWT would then carry
arbitrary tenants into the handler.

## What Changes

- A new, optional server-level hook, the *tokenless access interceptor*, which the access manager consults for a
  role-protected route **only** when the request carries no `Authorization` header at all.
- The hook decides: grant (the request proceeds to the handler, with whatever context attributes the hook set),
  decline (the normal `401` follows, with a rejection reason), or throw its own `HttpException` (for example a
  `403`), which propagates unchanged.
- Requests that carry an `Authorization` header keep the exact current behaviour - signature, expiry and role
  checks - whether or not a hook is registered. A present but invalid token is never handed to the hook.
- Without a registered hook, behaviour is unchanged for every request. Not breaking.

## Capabilities

### New Capabilities
- `tokenless-access`: an application-supplied fallback authentication for role-protected routes, for requests
  that carry no bearer token.

### Modified Capabilities

## Impact

- `HttpAccessManager.checkAccess`, `HttpServer` (setter/getter for the hook), a new functional interface in
  `info.unterrainer.commons.httpserver.accessmanager`.
- Public API: additive only. Released as a patch through the normal master pipeline (Reposilite); no `#minor`
  Maven Central publish needed, as the only consumer is the elite-server.
- Follow-up outside this repo: the elite-server implements the hook (logger token in the `X-Logger-Token`
  header, enabled per deployment by `ELITE_BULK_VALUE_MIN_AUTH=logger-token`) and bumps its `http-server`
  dependency. That is its own change in `java-elite-server`.
