## 1. API

- [ ] 1.1 Add `TokenlessAccessInterceptor` (`@FunctionalInterface`, `boolean grant(Context, Set<Role>)`) with
      Javadoc on the contract (only called without `Authorization` header; `true` skips the role check; throw for
      a specific error); verify `mvn compile` succeeds
- [ ] 1.2 Add `tokenlessAccessInterceptor` with setter/getter to `HttpServer` next to `userAccessInterceptor`;
      verify `mvn compile` succeeds

## 2. Access manager

- [ ] 2.1 In `HttpAccessManager.checkAccess`, after the open-route return and before the `tokenVerifier == null`
      rejection, consult the interceptor when the `Authorization` header is absent or blank; on decline set the
      rejection reason and throw `UnauthorizedException`; verify by the tests in 3.1

## 3. Tests and release

- [ ] 3.1 Add an end-to-end test class that starts a server with a role-protected route and covers every scenario
      of `specs/tokenless-access/spec.md` (grant with attribute visible in the handler, decline → 401 with reason,
      throw → its status, Authorization header present → hook not called, no hook → 401, open route → hook not
      called); verify `mvn test` is green
- [ ] 3.2 Document the hook in `README.md` (access manager section); verify the section exists
- [ ] 3.3 Commit and push to master, verify the pipeline is green and the new version is on Reposilite; note the
      version for the elite-server follow-up change
