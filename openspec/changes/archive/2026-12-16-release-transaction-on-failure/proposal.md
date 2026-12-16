## Why

`GenericHandlerGroup` never returns the database connection of a request that fails inside its transaction. On
2026-12-16 this stopped the overmind-server from answering HTTP for about 4 hours, until a restart: 243 HTTP
threads were waiting in `JpqlTransactionManager.beginTransaction`, and 70 idle open transactions in MariaDB held
the whole c3p0 pool (max 70). `getEntry` begins the transaction, `getJpaById` throws `NotFoundException` for a
missing row, and `transaction.end()` is never reached. The likely trigger (inferred, not seen in an access log) is
a GUI page that fetches two missing ids on each load. Any client that may call `GET /x/:id` can exhaust the pool
with unknown ids.

The same defect was found in `create` on 2026-10-07 in the elite-server: a throwing `preInsertSync` hook left its
transaction open, and the row lock it held blocked every later writer until the server was stopped.

## What Changes

- `GET` single, `GET` list, `POST` and the lookup at the start of `PUT` release their transaction on every failure
  path: missing or non-numeric id, failing DAO call, failing mapping, throwing or cancelling hook.
- On these paths the transaction is **rolled back**, not committed. Nothing a failed request wrote becomes visible,
  which is also the case today.
- `DaoTransaction` gets a `rollback()` default method; `JpqlTransaction` implements it.
- `JpqlTransactionManager.beginTransaction` closes its `EntityManager` when the transaction cannot be started.
- Status codes, response bodies and the success paths stay as they are. Not breaking.

## Capabilities

### New Capabilities
- `handler-transactions`: when the generic CRUD handlers commit, roll back and release the transaction of a request.

### Modified Capabilities

## Impact

- `GenericHandlerGroup` (`getEntry`, `getList`, `create`, `fullUpdate`), `DaoTransaction`, `JpqlTransaction`,
  `JpqlTransactionManager`.
- Public API: additive only. Patch release through the master pipeline (Reposilite), no `#minor`.
- New test-scope dependency: H2, for tests against a real connection pool.
- Follow-up outside this repo: java-overmind-server bumps `http-server` from `1.0.11` to the new version, as its own
  change. The elite-server is affected by the same defect and should be bumped too.
