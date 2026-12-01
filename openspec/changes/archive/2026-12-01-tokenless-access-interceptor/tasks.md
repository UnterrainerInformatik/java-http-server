## 1. API

- [x] 1.1 Add `TokenlessAccessInterceptor` (`@FunctionalInterface`, `boolean grant(Context, Set<Role>)`) with
      Javadoc on the contract (only called without `Authorization` header; `true` skips the role check; throw for
      a specific error); verify `mvn compile` succeeds
- [x] 1.2 Add `tokenlessAccessInterceptor` with setter/getter to `HttpServer` next to `userAccessInterceptor`;
      verify `mvn compile` succeeds

## 2. Access manager

- [x] 2.1 In `HttpAccessManager.checkAccess`, after the open-route return and before the `tokenVerifier == null`
      rejection, consult the interceptor when the `Authorization` header is absent or blank; on decline set the
      rejection reason and throw `UnauthorizedException`; verify by the tests in 3.1

## 3. Tests and release

- [x] 3.1 Add an end-to-end test class that starts a server with a role-protected route and covers every scenario
      of `specs/tokenless-access/spec.md` (grant with attribute visible in the handler, decline → 401 with reason,
      throw → its status, Authorization header present → hook not called, no hook → 401, open route → hook not
      called); verify `mvn test` is green
- [x] 3.2 Document the hook in `README.md` (access manager section); verify the section exists
- [x] 3.3 Commit and push to master, verify the pipeline is green and the new version is on Reposilite; note the
      version for the elite-server follow-up change

## Notes from apply

- `HttpServerConfiguration` now falls back to a system property of the same name when the environment variable is
  absent (environment still wins). Needed so that the E2E test (`TokenlessAccessE2ETests`) binds a free port of its
  own under the prefix `TOKENLESS_E2E_`; a JVM cannot set its own environment, and port 8080 is commonly taken.
- The E2E test runs a JWKS stub with a generated key pair, so valid, expired, forged and wrong-role tokens are
  checked against real signatures without Keycloak.
- The suite's 4 pre-existing errors (`HttpServerTests` and `ObjectMapperMappingTests` need a database,
  `RawBodyStreamingE2ETests` needs a free port 8080) are unchanged; the pipeline skips tests.
- Released as `http-server` **1.0.12** (pipeline green, jar and pom uploaded to Reposilite). The elite-server is
  still on `1.0.10`; its follow-up change bumps to `1.0.12`.
