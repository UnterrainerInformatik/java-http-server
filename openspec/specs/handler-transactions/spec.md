# handler-transactions Specification

## Purpose

Defines when the generic CRUD handlers commit, roll back and release the database transaction of a request, so that no
request, however it ends, keeps a connection.

## Requirements

### Requirement: Every transaction is finished exactly once
A generic handler that begins a transaction SHALL finish it exactly once, by a commit or a rollback, before the request
ends, whatever the outcome of the request. Finishing it SHALL return its connection to the pool.

#### Scenario: More failing requests than connections
- **WHEN** more requests for missing ids have been answered than the pool has connections, and then a valid request
  arrives
- **THEN** the valid request is answered normally

#### Scenario: Commit fails
- **WHEN** the commit of a request that was successful until then fails
- **THEN** the commit's exception propagates and the handler does not try to finish the transaction a second time

#### Scenario: Transaction cannot be started
- **WHEN** beginning the transaction on a new entity manager fails
- **THEN** that entity manager is closed and the original exception propagates

### Requirement: Failing reads are rolled back
When a `GET` for a single record or a list fails or is cancelled after its transaction has begun, the handler SHALL roll
the transaction back.

#### Scenario: Missing id
- **WHEN** a client gets a record by an id that does not exist
- **THEN** the server answers `404` and the transaction is rolled back

#### Scenario: Non-numeric id
- **WHEN** a client gets a record by a non-numeric id
- **THEN** the server answers `400` and no transaction stays open

#### Scenario: List query fails
- **WHEN** the DAO throws while reading a list
- **THEN** the transaction is rolled back and the DAO's exception propagates

#### Scenario: Hook fails or cancels
- **WHEN** a synchronous post-get hook, for a single record or a list, throws or cancels
- **THEN** the transaction is rolled back, including anything the hook wrote through the entity manager it was given

### Requirement: A failed create commits nothing
When a `POST` fails or is cancelled after its transaction has begun, the handler SHALL roll the transaction back and
SHALL NOT submit any asynchronous post-insert hook.

#### Scenario: Pre-insert hook fails or cancels
- **WHEN** a synchronous pre-insert hook throws or cancels
- **THEN** the transaction is rolled back, and locks the hook took are released

#### Scenario: Insert fails
- **WHEN** the DAO throws while creating the record, for example on a constraint violation
- **THEN** the transaction is rolled back, the DAO's exception propagates, and no asynchronous post-insert hook is
  submitted

#### Scenario: Post-insert hook fails or cancels
- **WHEN** a synchronous post-insert hook throws or cancels after the record was written
- **THEN** the record is not committed and no asynchronous post-insert hook is submitted

#### Scenario: Invalid JSON
- **WHEN** the body of a `POST` is not valid JSON
- **THEN** the server answers `400` and no transaction is begun

### Requirement: A failed lookup of a full update is rolled back
When a `PUT` fails while looking up the record to update, the handler SHALL roll the transaction back and SHALL NOT
submit any asynchronous post-modify hook.

#### Scenario: Missing id
- **WHEN** a client puts a record to an id that does not exist
- **THEN** the server answers `404`, the transaction is rolled back, and no asynchronous hook is submitted

#### Scenario: Non-numeric id
- **WHEN** a client puts a record to a non-numeric id
- **THEN** the server answers `400`, no transaction stays open, and no asynchronous hook is submitted

### Requirement: Cleanup never hides the original error
When rolling back fails, the exception that caused the rollback SHALL still propagate, with the rollback's exception
attached to it as suppressed.

#### Scenario: Rollback fails after a missing id
- **WHEN** a client gets a missing id and the rollback throws
- **THEN** the server still answers `404`

### Requirement: Successful requests commit once
A successful request SHALL commit its transaction exactly once, and asynchronous post-write hooks SHALL be submitted
only after that commit.

#### Scenario: Successful create
- **WHEN** a `POST` succeeds
- **THEN** the record is committed once and the asynchronous post-insert hooks are submitted afterwards
