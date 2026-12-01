## Context

`HttpAccessManager.checkAccess` first runs `persistUserInfoInContext`, which reads the bearer token *without*
verifying it, copies its claims (tenants, roles, user) into the context and calls the `UserAccessInterceptor`.
Open routes return right after that; role-protected routes then throw `UnauthorizedException` when there was no
usable token, or verify signature, expiry and roles. See proposal.md for why a consuming server needs a second way
in.

## Goals / Non-Goals

**Goals:**
- One generic hook; the library knows nothing about logger tokens, headers or tenants.
- Zero behaviour change for any request that has an `Authorization` header, and for servers that register no hook.

**Non-Goals:**
- No built-in API-key or shared-secret implementation in the library.
- No per-route registration of the hook; the consumer decides by path inside the hook.
- No change to how open routes treat an unverified bearer token (a known property, out of scope here).

## Decisions

**Trigger only on an absent or blank `Authorization` header, not on "no usable token".**
`persistUserInfoInContext` also returns `null` for an unreadable, inactive or non-bearer token. Offering those to
the hook would let a request with a broken token fall back to the alternative scheme, which blurs the error a
caller sees and gives an attacker a second path for a request that already failed OAuth. Alternative considered:
call the hook whenever the verifier is `null` - rejected for that reason.

**Signature: `boolean grant(Context ctx, Set<Role> permittedRoles)` on a new `@FunctionalInterface`
`TokenlessAccessInterceptor`.**
Returning `true` grants and skips the role check - the hook is fully responsible for authorization, and gets the
permitted roles so it can decide by them if it wants. Returning `false` declines; the access manager sets the
rejection reason "No bearer token, and tokenless access was declined." and throws `UnauthorizedException`, so the
consumer's after-handlers (the elite-server's `AuthFailureLogHandler`) see the usual `401`. A thrown
`HttpException` propagates through the existing catch-all, which re-throws. Alternative considered: a `Consumer`
that throws to reject - rejected, because "not mine" (decline) must be distinguishable from "mine, but wrong"
(throw) without exceptions for control flow.

**Registered on `HttpServer` next to `UserAccessInterceptor`** (`setTokenlessAccessInterceptor` /
`getTokenlessAccessInterceptor`), read through the `JAVALIN_SERVER` attribute exactly as the user interceptor is.
Keeps the access manager's constructor unchanged.

**Placement in `checkAccess`:** after the open-route early return, before the `tokenVerifier == null` rejection,
and only when the header is absent/blank.

## Risks / Trade-offs

- [A hook that grants too broadly opens every role-protected route] → the contract and Javadoc state that the hook
  must restrict itself by path and credential; the elite-server implementation limits it to two ingest paths and
  a configuration switch.
- [The hook bypasses the role check] → intended; documented on the interface.
- [The catch-all in `checkAccess` logs every exception at `ERROR` with a stack trace] → unchanged behaviour; the
  consumer keeps that logger `OFF` as today.

## Migration Plan

Additive. Release through the master pipeline (Reposilite), then bump `http-server` in the elite-server as part of
its follow-up change. Rollback: don't register the hook, or revert the dependency.
