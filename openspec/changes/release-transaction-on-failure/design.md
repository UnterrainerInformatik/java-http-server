## Context

See proposal.md for the incident. State of the handlers in `GenericHandlerGroup`:

| Handler | Today |
|---|---|
| `getEntry`, `getList`, `create` | `end()` only on the success path: every failure after the begin leaks |
| `fullUpdate` | `end()` in a `finally`, but `getJpaById` runs before the `try`: a missing or non-numeric id leaks |
| `delete`, `HandlerUtils.getJpaById(ctx, dao)` | `end()` in a `finally`: no leak |

`JpqlTransaction.end()` means flush, **commit**, close. `DaoTransaction` has no way to give up a transaction.

## Goals / Non-Goals

**Goals:**
- Every transaction a generic handler begins is finished exactly once, on every path.
- The client and the log see the original error, not one caused by the cleanup.
- What is committed and what is not stays as it is today.

**Non-Goals:**
- `fullUpdate` and `delete` also commit after a failing hook. Questionable, and pinned for a cancelled `PUT` by
  `PostWriteHookOrderTests`, but a separate topic.
- `getList` swallows interceptor exceptions at `DEBUG` and returns the unfiltered list. Separate change.
- No change to when async hooks are submitted. Async pre-insert and post-get hooks still run before the transaction
  ends, also for a request that fails later.

## Decisions

**Roll back on failure in all four places, instead of moving `end()` into a `finally`.**
Checked with a small program against the real `JpqlTransaction`, Hibernate 6.1.2 and H2, with `end()` in a `finally`:

| Failure inside the transaction | Result of commit-in-`finally` |
|---|---|
| Missing row, invalid JPQL, query failing in the DB | original exception reaches the caller |
| Hook writes a row, then throws | **the row is committed** |
| Insert violates a unique constraint | original exception is **replaced** by Hibernate's `AssertionFailure: null id in T entry` |

For `create` this rules the `finally` out: a failed `POST` would commit its row. The reads look harmless, but
`PostGetSingleSync` and `PostGetListSync` also get the `EntityManager`, so a hook that writes (an access log, for
example) and then fails would be committed, which does not happen today. One rule for all is also easier to check.

**Success and failure are separated by structure, not by a flag.**

```java
DaoTransaction<E> transaction = dao.getTransactionManager().beginTransaction(ctx);
J json;
try {
	// lookup, mapping, hooks
} catch (Throwable t) {
	rollback(transaction, t);
	throw t;
}
transaction.end();
```

`end()` stays outside the `try`. It already rolls back and closes when the commit fails, so a rollback after it would
finish the transaction twice. The same holds for the async dispatch after it. `Throwable`, not `Exception`, because an
`Error` (a `NoClassDefFoundError` in a mapper, for example) leaks just the same; Java's precise rethrow keeps the
method signatures. In `fullUpdate` only the lookup gets this block, the existing `try`/`finally` is not touched.

**A cancelled `POST` stays uncommitted** (confirmed by Gerald, 2026-12-16). A `postInsertSync` hook that cancels
(`GracefulCancelationException`, answered with `200`) leaves no row, and no async post hook runs, as today. `PUT` and
`DELETE` do commit after such a cancel. Aligning them would be a behaviour change, not part of this leak fix.

**A failing rollback never hides the original error.** The private helper `rollback(transaction, t)` catches whatever
`transaction.rollback()` throws and attaches it with `t.addSuppressed(...)`.

**`rollback()` is a default method that throws `UnsupportedOperationException`.**
`DaoTransaction` is public, so an abstract method would break outside implementations. No implementation besides
`JpqlTransaction` and the anonymous one in `PostWriteHookOrderTests` was found in the projects on this machine; the
elite-server only uses the interface. Alternatives for the fallback:
- Delegate to `end()`: releases the connection, but silently commits a failed request. Rejected.
- Do nothing: leaks silently. Rejected.
- Throw: such an implementation leaks as it does today, but visibly, as a suppressed exception on the original
  error. Nothing gets worse for it, and the Javadoc says to implement the method. Chosen.

**`JpqlTransaction.rollback()` rolls back if the transaction is active, and closes the `EntityManager` in a
`finally`.** It does not flush.

**`beginTransaction` closes the `EntityManager` if `begin()` throws**, with the same suppression rule.

**Tests: handler order with the existing fakes, pool behaviour with H2.** `PostWriteHookOrderTests` already has a fake
DAO, transaction and context. It cannot show that a connection really returns to the pool, so one test class uses
`JpqlTransactionManager` with H2 and a c3p0 pool of 3. The same program showed that the 4th `beginTransaction` blocks
after 3 unreleased transactions, so this test reproduces the incident. Alternative: a mocked `EntityManager` only.
Rejected as the only check, because it would repeat our assumptions about Hibernate.

## Risks / Trade-offs

- [A hook that deliberately writes and then throws in a `GET` or `POST`, expecting the write to stay] → such a write
  is not committed today either. Hooks that need it use their own transaction.
- [Outside `DaoTransaction` implementations do not get the fix by themselves] → see the decision above.
- [The pipeline skips tests] → run `mvn test` locally before the push and compare with the baseline in tasks.md.

## Migration Plan

Additive. Push to master releases a patch version to Reposilite; consumers bump. Rollback: revert the dependency bump.
