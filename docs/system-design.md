# System Design — Unified Service Scheduler

Design of the service-appointment booking backend. What the system must do, including
the API contract and error types, is in [`spec.md`](spec.md); the full data model is in
[`erd.md`](erd.md); the build order is in [`tasks.md`](tasks.md); the record of where AI
output was wrong is in [`ai-log.md`](ai-log.md).

**Contents**

1. [Overview](#1-overview)
2. [Architecture diagram](#2-architecture-diagram)
3. [Components and their roles](#3-components-and-their-roles)
4. [Data flow](#4-data-flow)
5. [Data model](#5-data-model)
6. [Concurrency and conflict handling](#6-concurrency-and-conflict-handling)
7. [Technologies](#7-technologies)
8. [Observability strategy](#8-observability-strategy)
9. [Scalability, performance, reliability, maintainability](#9-scalability-performance-reliability-maintainability)
10. [Assumptions](#10-assumptions)
11. [Trade-offs and design decisions](#11-trade-offs-and-design-decisions)
12. [Known limitations](#12-known-limitations)
13. [Future work](#13-future-work)
14. [How GenAI assisted the design](#14-how-genai-assisted-the-design)

---

## 1 Overview

A customer asks to book a service for a vehicle, at a dealership, at a chosen start
time (R1). The booking is confirmed only if **one service bay and one qualified
technician** of that dealership are both free for the **whole** service duration (R2).
On success the system stores an appointment that links customer, vehicle, technician
and service bay (R3).

The system is a single Spring Boot application (a *modular monolith*) in front of one
PostgreSQL database. There is no user interface: clients are mocked with the OpenAPI
contract, cURL examples and `requests.http`.

Availability is protected in two layers, each with its own job:

| Layer | What it does | What it guarantees |
|---|---|---|
| Application | Validates the request; then, in one transaction and holding the dealership's lock, runs the candidate query to choose a free (bay, qualified technician) pair and inserts it. On a lost race it retries with the next pair (at most 3 attempts, each in its own transaction). | That parallel requests for one dealership each get their own pair on the first try, and that every failure gets a clear error. It is a convention between well-behaved writers, not a guarantee. |
| Database | Three exclusion constraints reject, at write time, any second active booking that overlaps on the same bay, technician or vehicle. | Correctness. No overlap can be stored, whatever the application does and however many instances run. |

They interact at one point: when PostgreSQL rejects an insert (SQLState `23P01`, or
`40P01` when it breaks a deadlock between two inserts), the application translates the
rejection into "try the next pair" or a 409. Correctness
depends only on the database layer; the application layer makes the outcome fast and
understandable (Section 6).

---

## 2 Architecture diagram

**Figure 1.** Runtime architecture.

```mermaid
flowchart TB
    subgraph clients["Clients (mocked)"]
        curl["cURL / requests.http"]
        swagger["Swagger UI"]
        tests["Tests: HTTP client + Testcontainers"]
    end
    subgraph app["Spring Boot application (one deployable, stateless)"]
        subgraph modules["Modules (package by feature)"]
            web["appointment.api<br/>controllers, validation,<br/>request/response DTOs"]
            appt["appointment<br/>application, domain,<br/>infrastructure"]
            cat["catalog<br/>dealerships, service types, skills"]
            cus["customer<br/>customers, vehicles"]
            sh["shared<br/>problem details, clock,<br/>correlation id"]
        end
        act["Actuator<br/>health, metrics"]
    end
    subgraph infra["Infrastructure"]
        db[("PostgreSQL 16<br/>btree_gist, Flyway")]
        obs["Observability<br/>JSON logs, Prometheus,<br/>OTLP traces"]
    end

    curl -->|"HTTP JSON"| web
    swagger -->|"HTTP JSON"| web
    tests -->|"HTTP JSON"| web
    web --> appt
    appt -->|"read service"| cat
    appt -->|"read service"| cus
    appt -->|"lock, candidate query, INSERT"| db
    cat -->|"JPA"| db
    cus -->|"JPA"| db
    act -->|"health check"| db
    app -.->|"logs, metrics, traces"| obs
```

**Figure 2.** Allowed module dependencies (one direction only; checked by ArchUnit).
Dashed: allowed, but unused today, because `resource` holds no code yet.

```mermaid
flowchart TD
    appointment --> customer
    appointment --> catalog
    appointment -.-> resource
    resource -.-> catalog
```

Every module may use `shared`; `shared` depends on no module.

---

## 3 Components and their roles

**Table 1.** Modules.

| Module | Role | Owns tables | Used by |
|---|---|---|---|
| `appointment` | The booking use case: REST endpoints, check order, candidate search, attempts and retry, idempotency. | `appointment` | — |
| `resource` | Service bays, technicians and the skills each technician holds. **Tables only**: the package is an empty placeholder, since nothing but the candidate query reads these tables and only the seed fills them. | `service_bay`, `technician`, `technician_skill` | `appointment`, through the candidate query |
| `catalog` | Reference data: dealerships and their opening hours, skills, service types and their required skills. | `dealership`, `dealership_opening_hours`, `skill`, `service_type`, `service_type_required_skill` | `appointment`, `resource` |
| `customer` | Customers and their vehicles. | `customer`, `vehicle` | `appointment` |
| `shared` | Cross-cutting code only: the error model base type and the `ProblemDetail` advice, an injectable `Clock`, the correlation id filter. No business rules, no tables. | — | all |

Only `appointment` has internal layers, because only it has logic worth layering:

| Package | Holds | May depend on |
|---|---|---|
| `appointment.api` | REST controllers, request/response DTOs. | `application` |
| `appointment.application` | `BookAppointmentService` (retry loop, no transaction) and `BookingAttempt` (`@Transactional`, one attempt). | `domain`, the read services of other modules |
| `appointment.domain` | Plain Java rules: booking interval (`end = start + duration`), opening-hours check, outcomes and domain exceptions. No Spring, no JPA. | `shared` only |
| `appointment.infrastructure` | The `appointment` JPA entity and repository, the dealership lock, the candidate SQL query, translation of SQL errors into domain exceptions. | `domain` |

`catalog` and `customer` are flat feature packages. Each exposes a read service
returning read models (records) and keeps its JPA entities and repositories
package-private, so no other module can touch them. One documented exception: the
candidate query in `appointment.infrastructure` **reads** the `resource` and `catalog`
tables in one SQL statement, because the free-pair search must see one consistent
snapshot and would be slow as several module calls. Writing is always done by the
owning module only (A11).

Other components:

| Component | Role |
|---|---|
| PostgreSQL 16 | Stores all data; enforces keys, composite foreign keys, CHECKs and the three exclusion constraints. |
| Flyway | Applies `db/migration` (schema) at start-up; `db/seed` (demo data) only in the `demo` profile. |
| Spring Boot Actuator | `/actuator/health` (includes the database), `/actuator/prometheus` metrics. |
| springdoc-openapi | Generates the OpenAPI document and Swagger UI from the code; a contract test compares it with `docs/openapi.yaml`. |

---

## 4 Data flow

`POST /api/v1/appointments` with `customerId`, `vehicleId`, `serviceTypeId`,
`dealershipId`, `startAt`, and optionally the header `Idempotency-Key`.

**Figure 3.** Booking request, end to end.

```mermaid
sequenceDiagram
    participant C as Client
    participant W as AppointmentController
    participant S as BookAppointmentService (no transaction)
    participant A as BookingAttempt (one transaction per call)
    participant DB as PostgreSQL
    C->>W: POST /api/v1/appointments
    W->>W: validate request shape (400 invalid-request)
    W->>S: book(command)
    opt Idempotency-Key present
        S->>DB: find appointment by key
        Note over S: found with same body returns it, other body is rejected
    end
    S->>DB: read dealership and hours, service type, customer, vehicle (404 if unknown)
    Note over S: start in future, at most one year ahead,<br/>inside one opening window,<br/>vehicle owned by customer (400)
    loop at most 3 attempts
        S->>A: tryBook(command)
        A->>DB: BEGIN, take the dealership's advisory lock
        Note over A,DB: waits for the attempt that holds it, if any
        A->>DB: vehicle already booked in the interval?
        A->>DB: candidate query (free bay x qualified technician)
        alt vehicle booked
            A-->>S: VehicleAlreadyBookedException
            Note over S: 409 vehicle-already-booked
        else no candidate
            A-->>S: SlotUnavailableException
            Note over S: 409 slot-unavailable
        else candidate found
            A->>DB: INSERT appointment, flush
            alt success
                A->>DB: COMMIT (releases the lock)
                A-->>S: appointment
                S-->>W: created
                W-->>C: 201 Created + Location
            else bay or technician taken (23P01) or deadlock (40P01)
                A-->>S: SlotTakenException (rolled back)
                Note over S: next attempt, new transaction
            else vehicle taken (23P01)
                A-->>S: VehicleAlreadyBookedException
                Note over S: 409 vehicle-already-booked
            end
        end
    end
    Note over S: 3 attempts lost: 409 slot-unavailable
    opt Idempotency-Key present and the answer is a 409
        S->>DB: find appointment by key again, new transaction
        Note over S: same body gives 200, other body 422, not found keeps the 409
    end
```

Where each check lives: request shape in the controller; the idempotency look-up,
reference-data reads and lock-free booking rules in `BookAppointmentService`, outside
any write transaction; the vehicle and availability only inside `BookingAttempt`, under
the lock. The order of the
checks and the status code each one returns are part of the contract, defined in
[`spec.md` Section 6.1](spec.md#61-order-of-checks). Checking the vehicle there, before the pair, is what makes the answer follow that
order under concurrency too: of two parallel requests for the same vehicle and the last
free pair, the second hears about the vehicle, not about the slot. The vehicle exclusion
constraint covers what the lock does not: the same vehicle at two dealerships at once.

---

## 5 Data model

Eleven tables in four modules; full dictionary, DDL sketch and demo seed in
[`erd.md`](erd.md).

**Figure 4.** Core of the model (simplified; join tables shown as lines).

```mermaid
erDiagram
    dealership ||--o{ service_bay : has
    dealership ||--o{ technician : employs
    dealership ||--o{ dealership_opening_hours : "opens on"
    customer ||--o{ vehicle : owns
    technician }o--o{ skill : "holds (technician_skill)"
    service_type }o--o{ skill : "requires (service_type_required_skill)"
    appointment }o--|| dealership : at
    appointment }o--|| customer : "booked by"
    appointment }o--|| vehicle : for
    appointment }o--|| service_type : of
    appointment }o--|| service_bay : uses
    appointment }o--|| technician : "assigned to"
```

Key points:

- Instants are `timestamptz` (UTC). The appointment stores `start_at`, `end_at` and a
  generated `period = tstzrange(start_at, end_at, '[)')`, a half-open interval.
- Opening hours are local wall-clock `time` values per weekday, read in the
  dealership's IANA time zone.
- Composite foreign keys guarantee that the bay and the technician belong to the
  appointment's dealership, and that the vehicle belongs to the appointment's customer.
- Three exclusion constraints, all ignoring cancelled rows:

| Constraint | Forbids | On violation |
|---|---|---|
| `appointment_no_bay_overlap` | the same bay in two overlapping active appointments | try the next pair |
| `appointment_no_technician_overlap` | the same technician in two overlapping active appointments | try the next pair |
| `appointment_no_vehicle_overlap` | the same vehicle in two overlapping active appointments | 409 `vehicle-already-booked`, no retry |

- `appointment.idempotency_key` is UNIQUE; with `request_fingerprint` it implements
  safe client retries.

---

## 6 Concurrency and conflict handling

### 6.1 The problem

Booking is "check, then write". Two requests for the same slot can both read "bay 1 is
free", and both insert. Two things must hold: no overlap is ever stored, and requests do
not fail each other while pairs are still free. The exclusion constraints give the first,
at write time, whoever writes. They are bad at the second: as every request prefers the
same lowest pair (D6), parallel inserts collide, wait for each other in the constraint
check and are broken up only by deadlock detection, one second at a time. So attempts for
one dealership take turns (6.3), and the constraints stay as the final guard.

### 6.2 Candidate pairs

One SQL query (in `erd.md`, Appendix A.1) returns the free pairs for the slot: the
dealership's bays with no active appointment overlapping the interval, crossed with its
technicians who hold every required skill and have no overlapping appointment. Pairs
are ordered by `service_bay.code`, then `technician.code` (D6). The attempt takes the
first pair.

### 6.3 One transaction per attempt, one attempt per dealership at a time

- `BookAppointmentService` runs the retry loop and is deliberately **not**
  `@Transactional`.
- `BookingAttempt.tryBook` is `@Transactional` and is a separate bean, so the
  transactional proxy applies. Its steps: take the dealership's lock, check the vehicle,
  run the candidate query, insert with `saveAndFlush`, so that a constraint violation
  surfaces **inside** the attempt, in the infrastructure layer, not later at commit.
- The lock (`DealershipLock`) is a PostgreSQL transaction-level advisory lock,
  `pg_advisory_xact_lock`, on a hash of the dealership id. It lives in the shared
  database, so it holds across application instances, and PostgreSQL releases it at
  commit or rollback, also when the application dies.
- The lock is a statement **of its own, before** the queries. Under `READ COMMITTED`
  every statement gets a new snapshot when it starts, so the queries after the wait see
  what the previous holder committed. Taken inside the candidate query, the lock would
  come after that query's snapshot, and the query would choose the pair just taken.
- What it costs: bookings of one dealership run one after the other for the length of a
  short transaction, also when they are for different days. Other dealerships are not
  affected, except that waiting attempts hold connections of the shared pool. What it
  buys, measured with 10 free pairs and 10 parallel requests: 10 bookings in 0.2 s,
  against 1 to 4 bookings in 7 to 28 s without it (`ai-log.md` entry 20).
- The persistence adapter catches Spring's `DataIntegrityViolationException` (for
  `23P01`, `23505`) and `PessimisticLockingFailureException` (for `40P01`, `40001`;
  Spring raises e.g. `CannotAcquireLockException`, not a data-integrity exception). It
  walks the cause chain to the underlying `java.sql.SQLException`, reads
  `getSQLState()`, and identifies the constraint by its name, which PostgreSQL puts in
  the error message. It does not rely on Hibernate's constraint-name extraction alone,
  and it uses no `PSQLException` type: the JDBC driver stays a runtime-only dependency.
  It then **throws** a domain exception:

| Database error | Constraint | Exception | Service reaction |
|---|---|---|---|
| `23P01` | `appointment_no_bay_overlap`, `appointment_no_technician_overlap` | `SlotTakenException` | next attempt in a new transaction |
| `40P01` deadlock, `40001` serialization failure | — | `SlotTakenException` | same: a lost race; counts toward the 3 attempts |
| `23P01` | `appointment_no_vehicle_overlap` | `VehicleAlreadyBookedException` | 409 `vehicle-already-booked` |
| `23505` | `appointment_idempotency_key_uq` | `IdempotencyKeyConflictException` | idempotency look-up (6.5) |

- Why deadlocks can happen: PostgreSQL writes the new row and its index entries first
  and checks the exclusion constraints after. Two overlapping inserts can so each find
  the other's uncommitted row and wait for it, already on a single constraint; after
  `deadlock_timeout` (1 s) PostgreSQL aborts one of them with `40P01`. With the lock this
  is left to writers that do not share it: the same vehicle booked at two dealerships at
  once, or a write outside this application. The request is handled like a bay or
  technician conflict and never becomes a 500; for the vehicle, the next attempt finds
  it booked and answers 409 `vehicle-already-booked`.
- The domain conflict exceptions are unchecked (`RuntimeException`), so
  `@Transactional` rolls the attempt back when they leave `tryBook`.

- The adapter must never catch the violation and return normally: the transaction is
  already rollback-only, so the commit would fail with `UnexpectedRollbackException`
  and the client would get a 500 (found by a review subagent; `ai-log.md` entry 5).
- A new attempt is a new transaction, so its candidate query sees the winner's committed
  row and skips that pair.
- At most **3 attempts** (D11); then 409 `slot-unavailable`. Each lost race is logged
  with the constraint name and counted in metrics. With the lock, a lost race is an
  exception worth looking at, not normal contention.

### 6.4 Rejected alternatives

| Alternative | Why rejected |
|---|---|
| Return 409 on the first conflict | Wrong when another pair is still free; a lost race is not "fully booked" (`ai-log.md` entry 1). |
| `SELECT … FOR UPDATE SKIP LOCKED` on bay rows | Locks a whole bay, not a time interval: two requests for non-overlapping times on the same bay block or skip each other and produce false 409s; it also cannot stop an overlap written by another path (entry 2). |
| Savepoints inside one transaction | `JpaTransactionManager` can run nested transactions on JDBC savepoints, but rolling back to a savepoint does not roll back Hibernate's persistence context: the failed entity stays managed and dirty, and a session must not be reused after a flush failure anyway. One transaction per attempt is simpler and safer (entry 7). |
| No lock: let the exclusion constraints sort out parallel attempts, then retry | The first design. Correct, but parallel requests for one slot deadlock in the constraint checks, wait seconds, use up their attempts and are refused while pairs are free (entry 20). |
| More attempts, or a random choice among free pairs | More attempts add more one-second deadlock waits. A random choice makes collisions rarer, not impossible, and gives up the predictable order (D6). |
| Locks inside the application process, or a queue | A lock in one Java process does not hold across several instances; a queue adds moving parts. A lock in the database that all instances share has neither problem (6.3). |
| Locking the dealership row (`SELECT … FOR UPDATE`) | Works like the advisory lock, but also blocks every insert that references the dealership and any edit of its data, and makes `appointment` lock a table `catalog` owns. |
| `SERIALIZABLE` isolation | Would also prevent the anomaly, but fails with generic serialization errors that are harder to map to "which resource was taken", and costs throughput on every request. |

### 6.5 Idempotency

What a client gets for a repeated key (replay, reuse with another body, retry after a
failure) is contract: [`spec.md`](spec.md) BR-11 and AC-16 to AC-20. The mechanics:

- The key and a fingerprint of the normalised request are stored on the appointment in
  the same `INSERT`, so a key can never exist without its appointment, and a failed
  request stores nothing. No separate table or clean-up job is needed.
- The look-up by key runs before any attempt, in its own short read transaction.

**Rule: for a request with a key, every 409 is checked against the key first.** Every
path that would answer 409 (the vehicle check, no candidate pair, any constraint
conflict or deadlock, attempts exhausted) first runs one more look-up by key, in a new
transaction. Key found with the same fingerprint → 200 with that appointment; with a
different fingerprint → 422; not found → the 409 stands. In code this is one step at the
single exit of `BookAppointmentService` towards a 409.

**Why.** Two concurrent requests with the same key both find no key at first. Depending
on what else they ask for, the loser then fails in different ways: its vehicle check sees
the winner's committed appointment (`vehicle-already-booked`); its candidate query finds
no free pair; or its `INSERT` fails on the key (`23505`). One rule at the exit covers all of them. The winner's row is visible to the
second look-up: the loser either read it already committed, or waited for its commit.

The first key look-up also runs **before** the vehicle check, otherwise a plain
retry of a successful request would be rejected as `vehicle-already-booked`.

---

## 7 Technologies

**Table 2.** Technologies and why.

| Technology | Why |
|---|---|
| Java 25 | The current LTS release, so a long support window from day one; records, sealed interfaces and pattern matching keep domain outcomes and DTOs short and exhaustive. |
| Spring Boot 4 | The current stable major line; starting on it avoids a 3 → 4 migration soon after delivery. Mature web, transactions, validation and Actuator; the transaction model (proxies, rollback-only) is exactly what Section 6 relies on; the framework's JSpecify null annotations fit NullAway. |
| PostgreSQL 16 + `btree_gist` | Range types and exclusion constraints solve double booking declaratively, at write time, across any number of app instances. Few other databases offer this. |
| Spring Data JPA (Hibernate) + one native query | JPA for simple CRUD-shaped writes; the candidate search is plain SQL because it is a set query (anti-joins, relational division) that JPQL expresses poorly. |
| Flyway | Versioned, reviewable SQL migrations; the same scripts run in tests, Docker and CI. Seed data in a separate location, enabled by the `demo` profile only. |
| Gradle (single project) | One build, one `./gradlew check` gate; modules are packages checked by ArchUnit, not build modules (`ai-log.md` entry 3). |
| JUnit 6 (Jupiter), Testcontainers 2 (`postgres:16`) | Integration and concurrency tests run against real PostgreSQL, since the core guarantee lives in PostgreSQL features that an in-memory database cannot fake. |
| ArchUnit | Enforces module boundaries, no cycles and layer rules as tests, so the architecture cannot drift silently. |
| Spotless | One formatting standard, checked in `check`; no style debates in review. |
| Error Prone + NullAway | Error Prone catches common bug patterns at compile time, and any compiler or Error Prone warning fails the build in main and test code alike; NullAway checks null safety in `appointment.domain`, where the booking rules live. |
| PMD | Puts numbers on size, complexity, naming and redundancy in production code (`config/pmd/ruleset.xml`), so those parts of the clean-code rules are not left to review alone. |
| springdoc-openapi | Code-first OpenAPI and Swagger UI; the committed `docs/openapi.yaml` is compared with the generated document in a test, so docs cannot drift. |
| Micrometer, Actuator, OpenTelemetry bridge | Standard metrics and tracing for Spring Boot, exportable to Prometheus and any OTLP backend. |
| Docker Compose | One command starts PostgreSQL and the app, both with a healthcheck, for the demo. |
| GitHub Actions | Runs `./gradlew check` (format, static analysis, unit, integration, architecture and contract tests) on every push to `main` and on every pull request. |

Major versions are chosen here; exact versions of every library are pinned in the build
and verified to work together in slice S0. At bootstrap (2026-12-20) these were Gradle
9.9.4, Spring Boot 4.2.1 (which manages Flyway 12, JUnit 6.1, Testcontainers 2.0 and the
PostgreSQL driver), springdoc-openapi 3.3.0, Error Prone 2.54.0, NullAway 0.14.4,
ArchUnit 1.5.1 and Spotless 8.12.0; PMD 7.30.0 was added later. `build.gradle.kts` is the
source of truth. The JVM runs in UTC for tests and `bootRun`, because the JDBC driver
passes the JVM's zone to PostgreSQL, which rejects some host zone names.

---

## 8 Observability strategy

Goal: for any booking, answer "what happened, why, and how long did it take" without a
debugger.

**Logs.** JSON lines on stdout (Spring Boot's ECS format). A filter reads `X-Request-Id`
(or generates a UUID unless it is 1 to 128 visible ASCII characters without spaces),
puts it in the logging context (MDC) and echoes it in the response. A booking request
logs one summary line at the end, event `booking.finished`: outcome, attempts used, chosen bay and
technician or the problem type, duration. It is written by an interceptor around the
booking endpoint, so a request rejected before the controller (malformed body) gets one
too. The exception is a `POST` whose `Accept` header rules out JSON: Spring refuses it with
406 before it picks the endpoint, so the interceptor never runs and there is no summary
line. Each lost race logs the constraint name (`booking.slot_taken`). An unexpected
failure logs its stack trace once, event `request.failed`, from the error handler: there
the request and trace id are still in the logging context, which they no longer are when
the web server reports it. No personal data (names, emails) in logs; ids only.

**Metrics** (Micrometer, scraped from `/actuator/prometheus`):

| Metric | Type | Tags | Answers |
|---|---|---|---|
| `booking.requests` | counter | `outcome` = created, replayed, slot_unavailable, vehicle_already_booked, invalid, not_found, idempotency_key_reused | How many bookings succeed or fail, and why. A 4xx the booking service never saw (malformed body, unsupported media type) counts as `invalid`, except a 406, which is not counted here because it never reaches the endpoint; a 5xx has no outcome, and `http.server.requests` counts it. |
| `booking.attempts` | distribution summary | — | How often requests need a retry. The dealership lock makes that rare (6.3), so a mean above 1 points to the cases of limitation 4 (Section 12). Recorded only for requests that made at least one attempt. |
| `booking.conflicts` | counter | `constraint` (constraint name, or `deadlock`) | Which resource type was lost. One count per lost race (bay, technician, or `deadlock` for a deadlock or serialization failure), the conflicts that are retried; a vehicle or key conflict ends the request and shows in `booking.requests`. |
| `http.server.requests` | timer (built in) | uri, status | Latency percentiles per endpoint. |
| `hikaricp.*`, `jvm.*` | built in | — | Connection pool saturation, memory. |

**Traces.** Micrometer Tracing with the OpenTelemetry bridge, using the built-in
instrumentation only (HTTP server, JDBC where available); the trace id appears in the
logs. No custom spans: per-attempt detail goes to logs and metrics. Exported by OTLP
when an endpoint is configured; off by default in the demo.

**Health.** `/actuator/health` includes the database; the healthcheck in Docker Compose asks
it, and a future orchestrator can use it as readiness check.

Suggested alerts (not built): `slot_unavailable` rate rising sharply, mean attempts
above 1, p95 latency above the target in Section 9.

---

## 9 Scalability, performance, reliability, maintainability

**Scalability.** The application is stateless; all coordination happens in PostgreSQL,
so more instances can run behind a load balancer without changes. Contention is
partitioned by dealership: bookings of one dealership take turns (6.3), whatever their
interval, and different dealerships do not share a lock. More instances therefore
raise the total throughput, but not that of a single dealership, which is one short
transaction at a time. If that ever limits a dealership, the lock can be narrowed to
dealership and day, at the price of taking two locks for a slot that spans two UTC days. Growth paths: a read replica for
non-booking reads; partitioning `appointment` by time or dealership when it grows
large; one database per region, since dealerships do not share resources.

**Performance.** A booking runs a handful of indexed queries and one `INSERT`. The
overlap checks use the GiST indexes that the exclusion constraints create. A burst of
requests for one dealership queues on its lock, so the last one waits for all the short
transactions before it; meanwhile each waiting request holds a database connection, so a
burst larger than the pool (10 by default) also delays other dealerships a little.
Target: see A14; result in the README, *Latency*.

**Reliability.** Correctness does not depend on application code being bug-free: keys,
composite foreign keys, CHECKs and exclusion constraints reject bad data. Retries are
bounded, so a hot slot cannot cause unbounded work. Client retries are safe through
`Idempotency-Key`. Schema changes are versioned Flyway migrations, tested on every
build.

**Maintainability.** Package-by-feature modules with one-way dependencies, enforced by
ArchUnit. Requirements (`spec.md`) are traced to slices (`tasks.md`) and tests by id
(C-n, BR-n, AC-n). The API contract is generated from code and checked against the
committed file. Formatting and static analysis run in the same `./gradlew check` gate
locally and in CI.

---

## 10 Assumptions

Assumptions resolve gaps in the requirements. Each has an id that other documents
reference.

**Table 3.** Assumptions.

| ID | Assumption |
|---|---|
| A1 | Each service bay and each technician belongs to exactly one dealership. |
| A2 | A technician is available during all of the dealership's opening hours unless already booked (no shifts, breaks or leave). Every bay can serve every service type. |
| A3 | Service types form one catalogue shared by all dealerships. Each has a fixed duration in whole minutes. An appointment holds exactly one bay and one technician, unchanged, for the whole duration: `end = start + duration`. |
| A4 | A technician is qualified if they hold every skill the service type requires; if it requires none, every technician of the dealership qualifies. |
| A5 | A bay holds one vehicle and a technician works on one job at a time; a vehicle is at one place at a time. See `spec.md` BR-1 (half-open intervals), BR-4 and BR-7 (no overlaps). |
| A6 | A dealership is open at most one continuous window per weekday, in local time; a weekday without a window is closed. An appointment must start and end inside the same window of the same local day. No public holidays, no windows across midnight. |
| A7 | Instants are stored in UTC (`timestamptz`). The dealership's IANA time zone is used only to check opening hours. |
| A8 | A customer owns any number of vehicles; a vehicle has exactly one owner at a time, identified by a unique 17-character VIN (check digit not validated). The customer on an appointment is the vehicle's owner at booking time. |
| A9 | Dealerships, opening hours, service types, skills, bays, technicians, customers and vehicles already exist (demo seed or out-of-scope administration). The booking API only reads them. |
| A10 | Only new appointments in status `CONFIRMED` are created. `CANCELLED` is reserved so cancellation can be added without changing the constraints. |
| A11 | One database and one schema. Each table is owned, and written, by exactly one module. |
| A12 | The client chooses the start time; there is no time grid and no "suggest a free slot" function. See `spec.md` BR-2 (start in the future). |
| A13 | No authentication or authorisation: the client is a trusted, mocked caller. |
| A14 | Expected load is that of a few dealerships: tens of concurrent requests. Target, measured (result in the README, *Latency*): p95 latency of `POST /api/v1/appointments` under 300 ms at 20 concurrent clients, all booking different slots of one dealership, on one instance with a local database. |

---

## 11 Trade-offs and design decisions

**Table 4.** Decisions.

| ID | Decision | Rationale | Trade-off accepted |
|---|---|---|---|
| D1 | `skill` belongs to `catalog`, not `resource`. | With it in `resource`, the tables of `catalog` and `resource` would reference each other, and so would their code once both have some; ArchUnit's no-cycle rule would fail. | `resource` depends on `catalog` for skills (today only through a foreign key: `resource` has no code). |
| D2 | Support `Idempotency-Key` on booking; `idempotency_key` (UNIQUE) and `request_fingerprint` columns on `appointment`. | Makes retries after a timeout safe; key and appointment written in one `INSERT`. | Keys are global and kept forever (limitation 2). |
| D3 | Third exclusion constraint on the vehicle; violation → 409 `vehicle-already-booked`, no retry. | A vehicle cannot be in two bays at once; another pair cannot fix it. | One more index to maintain. |
| D4 | No technician shifts, no bay capabilities. | Not in the current requirements. | Every technician is assumed available in opening hours (A2). |
| D5 | No trigger for the skill rule; the candidate query filters and tests verify. | One place for the rule; readable DDL. | A query bug could book an unqualified technician; tests guard it. |
| D6 | Candidate pairs ordered by bay code, then technician code. | Deterministic, easy to test and explain. | Work concentrates on low codes. |
| D7 | No start-time grid; the client chooses (A12). | Not required. | Odd start times are allowed. |
| D8 | Keep the composite FK `(vehicle_id, customer_id)`. | Prevents booking someone else's vehicle at the data level. | Vehicle ownership cannot change once it has appointments. |
| D9 | `uuid` primary keys (`gen_random_uuid()`). | Unguessable in URLs; no count leak; app can generate ids. | Larger than `bigint`, less readable in demos. |
| D10 | No holidays, no multiple windows per day, no buffer time. | Not required. | See future work. |
| D11 | Attempts for one dealership take turns on a PostgreSQL advisory lock; a lost race is still retried, one transaction per attempt, at most 3 attempts. | Every free pair gets used, and requests for one dealership no longer wait for deadlock detection; the lock holds across instances and ends with the transaction (6.3). | Bookings of one dealership are serialised for the length of a short transaction, even for different days. |
| D12 | 400 errors use five problem types (`invalid-request`, `outside-opening-hours`, `start-not-in-future`, `start-too-far-ahead`, `vehicle-not-owned`), not one. | Each needs a different client action (fix the request, pick another, a later or an earlier time, fix the vehicle). Business-rule failures are 400 like any other request that cannot succeed as sent; 422 is kept for key reuse only, as the IETF Idempotency-Key draft recommends, so clients can tell a key problem apart by status alone. | More types to document. |
| D13 | `GET /api/v1/appointments/{id}` is included. | Gives the `Location` header of a 201 a real target and lets clients and the demo read a booking back. | One more endpoint. |
| D14 | A start may be at most one year ahead (`spec.md` BR-12). | Catches typing errors in the year, and keeps absurd dates away from calculations and the database, which cannot store them. | A fixed limit for all dealerships, chosen without a stated requirement. |

---

## 12 Known limitations

1. Vehicle ownership transfer is blocked once the vehicle has appointments (D8).
2. Idempotency keys are global and never expire; two clients choosing the same key
   would get 422. Only successful requests are remembered.
3. The skill rule and opening hours are enforced by the application only, not by the
   database.
4. The dealership lock only orders attempts that take it. A write outside this
   application, or two parallel bookings of one vehicle at two dealerships, can still meet
   in the exclusion constraints: a request then waits up to about a second for deadlock
   detection, and after 3 lost races it gets 409 even if a pair is free. No overlap is
   ever stored.
5. The lock limits one dealership to one booking transaction at a time (Section 9). The
   wait for it has no time limit of its own, and a waiting request holds a database
   connection. If the holder stalls without losing its connection, the waiters can use up
   the pool, and then requests of every dealership fail with a 500 after the pool's 30 s
   timeout. A `lock_timeout` with a documented answer would bound this.
6. Stable ordering concentrates work on the bays and technicians with the lowest codes.
7. Seed edits and deletions are not applied to an existing demo database, and the demo
   date is fixed when the seed first runs; recreate the demo database to refresh it.
8. No authentication (A13).

---

## 13 Future work

| Item | Likely change |
|---|---|
| Technician shifts and leave; bay capabilities (e.g. EV-equipped bays) | `technician_shift`, `bay_capability` tables; one more condition in the candidate query. |
| Load balancing across technicians | Different `ORDER BY` (e.g. fewest appointments that day). |
| Public holidays, several windows per day, buffer time | `dealership_closure` table; window number in the opening-hours key; buffer by widening `period`. |
| Cancellation and rescheduling | Uses the existing `status`; constraints already ignore cancelled rows. |
| Idempotency key scoping and expiry | Client id in the unique key; clean-up job or a separate table. |
| Slot suggestions ("next free time") | Reuses the candidate query over a range of start times. |
| Authentication and per-dealership authorisation | Spring Security; customer and dealership scoping. |

---

## 14 How GenAI assisted the design

**Set-up.** Claude (Claude Code) was the main agent and the only one that made
decisions, each confirmed by the author. Independent Claude review subagents, started
without the main agent's reasoning, reviewed drafts to get a read that was not anchored
on it. An external reference model (Gemini, a different vendor's model) was asked for
critiques; they were weighed as input and never decided anything. The significant cases
where AI output was wrong or changed are logged in [`ai-log.md`](ai-log.md) with how
they were caught.

**What the AI did well.** It drafted the data model, the exclusion-constraint approach,
the candidate query, the sequence diagrams and these documents quickly, and it kept the
assumptions explicit and numbered.

**Where it was wrong, and how that was caught.**

| Problem | Proposed by | Caught by | Fix |
|---|---|---|---|
| 409 on the first database conflict, although another pair could be free | main agent | external reference model | Try the next pair, bounded to 3 attempts. |
| `FOR UPDATE SKIP LOCKED` on bay rows | external reference model | main agent's analysis | Rejected: locks a bay, not an interval; exclusion constraints instead. |
| Per-module Maven commands | external reference model | main agent checked the build | Single Gradle project, `./gradlew check`. |
| `skill` in `resource` creates a module cycle | first agreement | main agent while drawing foreign keys | `skill` moved to `catalog` (D1). |
| Adapter returns "slot taken" inside a rollback-only transaction | main agent | review subagent | Throw `SlotTakenException`; retry outside the transaction. |
| Savepoint per attempt inside one transaction | main agent | main agent, reconsidering the JPA session model | One transaction per attempt (D11). |
| Parallel requests for one slot deadlocked in the constraint checks, waited seconds and were refused while pairs were free | main agent | independent review that ran larger bursts, after the last slice | Advisory lock per dealership before the candidate query (6.3; `ai-log.md` entry 20). |
| A same-key loser could answer 409 before re-reading the key; deadlocks (`40P01`) were unhandled | main agent | independent review subagent | Re-read the key on every 409 path (6.5); treat `40P01`/`40001` as a lost race (6.3). |

Tooling, not design: a review subagent also found that the project's Stop hook skipped
its checks after a commit made in the same turn (`ai-log.md` entry 6).

**How output was verified.** The design claims that matter for correctness are
checked by automated tests: concurrency tests against real PostgreSQL
(Testcontainers), architecture tests (ArchUnit), and a contract test for the API. The
DDL is verified on PostgreSQL 16 by the schema tests of slice S0. Where the AI and
the external reference model disagreed, the decision was made on a stated reason, not
on which model said it.
