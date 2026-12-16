## 1. Failing tests first

- [x] 1.1 Extend the fakes of `PostWriteHookOrderTests` (or move them to a shared test helper): row missing, path id
      settable, DAO methods that throw, a `rollback` event, a rollback that throws; verify the existing tests stay green
- [x] 1.2 Add handler tests for the `GET`, `POST`, `PUT`, cleanup and success scenarios of
      `specs/handler-transactions/spec.md`; verify that the leak scenarios fail for the expected reason
- [x] 1.3 Add H2 in test scope and a persistence unit with a c3p0 pool of 3; test through `JpqlTransactionManager` that a
      valid request succeeds after more than 3 failed ones, and that a record whose post-insert hook throws is not in the
      table; give the test a timeout, since the failure is a blocked thread; verify that it fails before the fix

## 2. Transaction API

- [x] 2.1 Add `DaoTransaction.rollback()` as a default method that throws `UnsupportedOperationException`, with Javadoc on
      the contract of `end()` and `rollback()`; verify `mvn compile` succeeds
- [x] 2.2 Implement `JpqlTransaction.rollback()`: roll back if active, always close, no flush; verify by 1.3
- [x] 2.3 Close the `EntityManager` in `JpqlTransactionManager.beginTransaction` when `begin()` throws; verify with a
      mocked `EntityManager`

## 3. Handlers

- [x] 3.1 Add the private rollback helper (suppressed exceptions) to `GenericHandlerGroup` and use it in `getEntry` and
      `getList`; verify the `GET` tests pass
- [x] 3.2 Use it in `create`, with `end()` and the async dispatch outside the guarded block; verify the `POST` tests pass
- [x] 3.3 Use it for the lookup in `fullUpdate`, leaving the existing `try`/`finally` alone; verify the `PUT` tests pass
      and `asyncPostModifyHookRunsAfterTheCommitOfACancelledPut` is unchanged

## 4. Documentation and release

- [x] 4.1 Describe in the extensions section of `README.md` what is rolled back when a sync extension throws or cancels,
      including the difference between `POST` and `PUT`/`DELETE`; verify the section exists
- [x] 4.2 Run `mvn test` and compare with the baseline at `dfd7496`: 51 tests, 3 errors (`HttpServerTests` needs a
      database; 2 in `ObjectMapperMappingTests`, "Error creating mapper"). `RawBodyStreamingE2ETests` also fails when port
      8080 is in use
- [x] 4.3 After Gerald's go-ahead, commit and push to master (no `#minor`); verify that the pipeline is green and the new
      version resolves from Reposilite
- [x] 4.4 Report the version to the java-overmind-server session, and update
      `reference_generic_insert_hook_transaction_leak.md` in the elite-server's `ai/memory` with the fixing version

## Notes from apply

- Against the unfixed handlers, 16 of the 21 handler tests failed and the pool tests ran into their timeout, as in the
  incident. The 5 others pin behaviour that was already right.
- `mvn test` after the fix: 80 tests, the same 3 errors as the baseline.
- The fakes moved from `PostWriteHookOrderTests` to `HandlerGroupTestBase`; its 8 tests are unchanged and pass.
- The H2 persistence unit uses `create`, not `create-drop`: dropping the schema needs a connection, so with a leak the
  teardown would hang instead of the test failing.
- The first release run (1.0.13) failed before the upload: the release profile rejects unused declared dependencies, and
  H2 is only loaded by name. It is now on the ignore list in `pom.xml`. To check this before a push, run
  `mvn verify -Prelease -Dmaven.test.skip=true`; a plain `mvn test` does not.
- Released as `http-server` **1.0.14** (pipeline green, resolves from Reposilite). 1.0.13 exists only as a tag.
