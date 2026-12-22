# Tasks — Unified Service Scheduler

How the system is built, as a sequence of thin vertical slices. What each slice must
achieve is defined in [`spec.md`](spec.md) (C-n, BR-n, AC-n); the design is in
[`system-design.md`](system-design.md).

**Working rules**

- One slice = one commit. The slice's commit also ticks its own checklist below. After
  the set-up commits before S0, two commits are outside the slices: the PMD gate, added between S2 and S3, and the fixes
  from the final review ([below](#after-the-slices-final-review-fixes)).
- Slices run strictly in order; no parallel work. A slice starts only when the previous
  one is committed with `./gradlew check` green.
- Every slice's Done checklist includes these common items:
  - tests named by behaviour (e.g. `rejectsBookingWhenNoQualifiedTechnicianIsFree`),
    not by ticket or slice;
  - `./gradlew check` green (format, compiler and Error Prone warnings in main and test
    code, NullAway on `appointment.domain`, PMD on `src/main`, unit, integration,
    ArchUnit, contract tests);
  - `spec.md` and `docs/openapi.yaml` updated in the same commit when behaviour or the
    API changes;
  - an entry in `ai-log.md` if the AI got something wrong in this slice;
  - Code, Tests and Docs reviews done (`review.md`), each finding fixed or answered.

**Overview**

| Slice | Goal | Acceptance criteria |
|---|---|---|
| S0 | Walking skeleton: full schema, demo seed, app starts | — (NFR-4, NFR-5) |
| S1 | Happy path: 201 + `Location`, `GET` by id, OpenAPI contract | AC-1, AC-19 |
| S2 | Validation: 400 and 404 | AC-11, AC-12, AC-13, AC-14, AC-15 (except the key checks) |
| S3 | Candidate query with skills; 409 `slot-unavailable` | AC-2, AC-3, AC-4, AC-7, AC-10 |
| S4 | Conflict handling and bounded retry; concurrency tests | AC-5, AC-6, AC-8 |
| S5 | Vehicle overlap: 409 `vehicle-already-booked` | AC-9 |
| S6 | Idempotency | AC-15 (key checks), AC-16, AC-17, AC-18, AC-20 |
| S7 | Observability | NFR-3 |
| S8 | Demo material and timed run | NFR-2, NFR-5 |

---

## S0 Walking skeleton

- **Goal.** A Spring Boot app that starts against PostgreSQL 16 with the **complete**
  schema, so later slices never edit or add schema for the booking constraints.
- **ACs covered.** None directly; NFR-4, NFR-5.
- **Depends on.** —
- **Done.**
  - [x] Gradle single project (Java 25, Spring Boot 4.x), Spotless, Error Prone, NullAway
        on `appointment.domain`. Pin exact versions of every library and verify that
        they work together (build, start, tests).
  - [x] Flyway `V1__schema.sql` from `erd.md` Section 6.1: all 11 tables, `btree_gist`,
        composite FKs, CHECKs, the three exclusion constraints and the UNIQUE
        `idempotency_key`. Remove "DDL not yet verified" from `erd.md` once it runs.
  - [x] `db/seed/R__demo_seed.sql` loaded only by the `demo` profile; tests use schema
        only.
  - [x] Package skeleton as in `system-design.md` Section 3: `appointment` with `api`,
        `application`, `domain`, `infrastructure`; flat `resource`, `catalog`,
        `customer`; `shared`.
  - [x] Install the provided `ArchitectureTest` and make it pass on the skeleton. The
        test is pre-written; agents do not edit it.
  - [x] Schema tests on Testcontainers: an overlapping insert on the same bay,
        technician or vehicle is rejected with `23P01`; touching intervals are
        accepted; a bay of another dealership is rejected by the composite FK; a
        cancelled row does not block.
  - [x] `/actuator/health` reports UP including the database.
  - [x] `docker-compose.yml` (app + PostgreSQL with healthcheck) and GitHub Actions
        running `./gradlew check`.
  - [x] Common items.

## S1 Happy path

- **Goal.** `POST /api/v1/appointments` books the first free bay and technician and
  returns 201 with `Location`; `GET /api/v1/appointments/{id}` reads it back.
- **ACs covered.** AC-1, AC-19.
- **Depends on.** S0.
- **Done.**
  - [x] Request/response DTOs; instants returned in UTC with `Z`.
  - [x] Simple free-pair query (bay and technician free in the interval; skills come in
        S3); `BookingAttempt` in its own transaction with `saveAndFlush`.
  - [x] `end_at = start_at + duration_minutes` computed in the domain.
  - [x] Problem-details handler in `shared` with `not-found` for `GET`.
  - [x] springdoc set up; `docs/openapi.yaml` committed; contract test fails when the
        generated document differs. API docs evolve with every later slice.
  - [x] Tests: `booksFreeBayAndTechnicianAndReturnsLocation`,
        `readsBookedAppointmentById`, `returnsNotFoundForUnknownAppointment`.
  - [x] Common items.

## S2 Validation

- **Goal.** Reject bad requests before any attempt, in the order of
  `spec.md` Section 6.1.
- **ACs covered.** AC-11, AC-12, AC-13, AC-14, AC-15 (body checks; the
  `Idempotency-Key` checks come in S6).
- **Depends on.** S1.
- **Done.**
  - [x] `invalid-request` with an `errors` list (bean validation, UUIDs, instant with
        offset).
  - [x] `not-found` for unknown customer, vehicle, service type, dealership.
  - [x] Opening-hours check in the domain using the dealership's IANA zone (same local
        day, inside the window, closed days); unit tests include a daylight-saving
        change day.
  - [x] `start-not-in-future` using an injected `Clock`; `vehicle-not-owned`.
  - [x] Tests named by behaviour for each problem type.
  - [x] Common items.

## S3 Candidate query with skills

- **Goal.** The full candidate query (`erd.md` Appendix A.1): free bays × free
  technicians holding every required skill, ordered by code; no pair → 409.
- **ACs covered.** AC-2, AC-3, AC-4, AC-7, AC-10.
- **Depends on.** S2.
- **Done.**
  - [x] Native query in `appointment.infrastructure`, read-only across module tables
        (documented exception, `system-design.md` Section 3).
  - [x] `slot-unavailable` when no pair exists.
  - [x] Tests: `rejectsWhenAllBaysAreBusy`,
        `rejectsWhenBayIsFreeButNoQualifiedTechnician`,
        `choosesTechnicianWhoHoldsEveryRequiredSkill`,
        `choosesLowestBayCodeThenLowestTechnicianCode`,
        `acceptsBookingThatStartsWhenAnotherEnds`.
  - [x] Common items.

## S4 Conflict handling and bounded retry

- **Goal.** Translate `23P01` (and `40P01`/`40001`) into `SlotTakenException`, retry
  outside the transaction with a new attempt, at most 3, as in `system-design.md`
  Section 6.3.
- **ACs covered.** AC-5, AC-6, AC-8.
- **Depends on.** S3.
- **Done.**
  - [x] Adapter reads SQLState and constraint name from the underlying `SQLException`
        and **throws**; it never returns normally from a failed flush. No
        `PSQLException` type at compile time (driver is runtime-only).
  - [x] Deadlock (`40P01`) and serialization failure (`40001`) handled as a lost race:
        rolled back, next pair, counted in the 3 attempts.
  - [x] Domain conflict exceptions are unchecked, so the attempt rolls back.
  - [x] `BookAppointmentService` (not transactional) loops over `BookingAttempt`
        (transactional, separate bean).
  - [x] Integration test on Testcontainers that each of the three exclusion constraints
        and the key UNIQUE maps to its exception:
        `mapsEachConstraintViolationToItsDomainException`.
  - [x] Concurrency tests on Testcontainers with a start barrier, asserting no 5xx:
        `exactlyOneOfManyParallelRequestsWinsTheOnlyBay`,
        `twoParallelRequestsBothSucceedWithTwoBaysAndTwoTechnicians`.
  - [x] Unit tests with a test double: `givesUpAfterThreeLostRaces`,
        `treatsDeadlockAsLostRace`.
  - [x] Common items.

## S5 Vehicle overlap

- **Goal.** A vehicle with an overlapping appointment gets 409
  `vehicle-already-booked`, with no retry.
- **ACs covered.** AC-9.
- **Depends on.** S4.
- **Done.**
  - [x] Pre-check before attempts. (The `appointment_no_vehicle_overlap` violation is
        already mapped to `VehicleAlreadyBookedException`, not retried, in S4.)
  - [x] Tests: `rejectsSecondOverlappingBookingForSameVehicle`,
        `rejectsOverlappingBookingForSameVehicleAtAnotherDealership`,
        `doesNotRetryWhenVehicleIsAlreadyBooked`.
  - [x] Common items.

## S6 Idempotency

- **Goal.** `Idempotency-Key` per `spec.md` BR-11, with the mechanics of `system-design.md` Section 6.5.
- **ACs covered.** AC-15 (empty or too long key), AC-16, AC-17, AC-18, AC-20.
- **Depends on.** S5.
- **Done.**
  - [x] `Idempotency-Key` empty or longer than 255 characters → 400
        `invalid-request`.
  - [x] Canonical fingerprint (SHA-256), with tests for normalisation (offset vs `Z`, id
        case).
  - [x] Look-up runs before the vehicle pre-check.
  - [x] For a keyed request, every 409 path (vehicle pre-check, no candidate, any
        constraint conflict or deadlock, attempts exhausted) first re-reads the key in
        a new transaction: same fingerprint → 200, different → 422, not found → 409.
  - [x] Tests: `rejectsEmptyOrTooLongIdempotencyKey`,
        `replaysOriginalAppointmentForSameKeyAndBody`,
        `rejectsSameKeyWithDifferentBody`,
        `parallelRequestsWithSameKeyCreateOneAppointment` (one 201, one 200, no 409,
        no 5xx), `replaysInsteadOfVehicleConflictForSameKey`,
        `failedRequestDoesNotReserveTheKey`.
  - [x] Common items.

## S7 Observability

- **Goal.** Logs, metrics and traces as in `system-design.md` Section 8.
- **ACs covered.** NFR-3.
- **Depends on.** S6.
- **Done.**
  - [x] `X-Request-Id` filter (read or generate, MDC, echo); JSON log format; one
        summary log line per booking; no personal data in logs.
  - [x] Metrics `booking.requests{outcome}`, `booking.attempts`,
        `booking.conflicts{constraint}`; `/actuator/prometheus`.
  - [x] Micrometer Tracing with the OpenTelemetry bridge, built-in instrumentation only
        (no custom spans); trace id in logs; OTLP off by default.
  - [x] Tests: `echoesRequestIdHeader`, `countsBookingsByOutcome`.
  - [x] Common items.

## S8 Demo material

- **Goal.** A reviewer can run and try the system in minutes; the latency target is
  measured.
- **ACs covered.** NFR-2, NFR-5.
- **Depends on.** S7.
- **Done.**
  - [x] Timed run: 20 concurrent clients against one instance and a local database;
        p95 of `POST /api/v1/appointments` and the tool and set-up used go into the
        README. Until then NFR-2 / A14 stay marked as an unverified target.
  - [x] `docs/requests.http`: reads the seeded appointment with `GET`, then shows 201,
        409 `slot-unavailable`, 409 `vehicle-already-booked`, touching interval,
        400, 404, idempotent replay and 422, using the seeded start and end times.
  - [x] README: build, run (`docker compose up`, `demo` profile), test, cURL examples,
        AI Collaboration Narrative (pointing to `ai-log.md` and `system-design.md`
        Section 14).
  - [x] Clean run from a fresh clone: `docker compose down -v && docker compose up`.
  - [x] Common items.

## After the slices: final review fixes

- **Goal.** Fix what two independent reviews of the finished system found.
- **ACs covered.** AC-21 to AC-25; NFR-2 measured again.
- **Depends on.** S8.
- **Done.**
  - [x] One attempt per dealership at a time (advisory lock); every free pair is used by a
        burst: `parallelRequestsUseEveryFreePair`,
        `parallelRequestsUseEveryQualifiedTechnician`.
  - [x] Vehicle checked under that lock, before availability:
        `parallelRequestsForSameVehicleAndOnlyPairReportTheVehicle`. This replaces the
        pre-check of S5 and the test `replaysInsteadOfVehicleConflictForSameKey` of S6.
  - [x] 404, 405, 406, 415 and 500 as problem details; the stack trace of a 500 logged
        with the request id and trace id.
  - [x] Booking horizon of one year (BR-12); `startAt` cut to microseconds (BR-10).
  - [x] Latency measured again with the lock; README updated.
  - [x] Documents corrected where they did not match the code.
  - [x] Common items.
