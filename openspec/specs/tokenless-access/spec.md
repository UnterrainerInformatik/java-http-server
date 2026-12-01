# tokenless-access Specification

## Purpose

Lets a consuming server authenticate requests to role-protected routes that carry no bearer token at all, by a
mechanism of its own choosing, without weakening the bearer-token checks for every other request.

## Requirements

### Requirement: Tokenless requests are offered to a registered interceptor
When a request reaches a route that declares roles (anything other than open-only), carries no `Authorization`
header or a blank one, and the server has a tokenless access interceptor registered, the access manager SHALL
call that interceptor with the request context and the route's permitted roles before rejecting the request.

#### Scenario: Interceptor grants access
- **WHEN** a request without `Authorization` header hits a role-protected route and the registered interceptor
  grants it
- **THEN** the route handler runs, and any context attributes the interceptor set are visible to it

#### Scenario: Interceptor declines
- **WHEN** a request without `Authorization` header hits a role-protected route and the registered interceptor
  declines it
- **THEN** the server answers `401`, the handler does not run, and the token rejection reason attribute is set

#### Scenario: Interceptor throws
- **WHEN** the registered interceptor throws an HTTP exception (for example forbidden)
- **THEN** the server answers with that exception's status and the handler does not run

### Requirement: Requests with an Authorization header never reach the interceptor
A request that carries a non-blank `Authorization` header SHALL be checked exactly as before - signature, expiry
and roles - and SHALL NOT be passed to the tokenless access interceptor, even when the token is unreadable,
invalid, expired or lacks the role.

#### Scenario: Invalid bearer token with interceptor registered
- **WHEN** a request with an expired or forged bearer token hits a role-protected route and an interceptor that
  would grant everything is registered
- **THEN** the server rejects the request as it does today, and the interceptor is not called

#### Scenario: Valid bearer token
- **WHEN** a request with a valid bearer token carrying a permitted role hits the route
- **THEN** the handler runs as today, and the interceptor is not called

### Requirement: No interceptor means no change
Without a registered tokenless access interceptor, the access manager SHALL behave exactly as before for every
request; open routes SHALL never consult the interceptor.

#### Scenario: No interceptor registered
- **WHEN** a request without `Authorization` header hits a role-protected route and no interceptor is registered
- **THEN** the server answers `401` as before

#### Scenario: Open route
- **WHEN** a request without `Authorization` header hits an open route
- **THEN** the handler runs and the interceptor is not called
