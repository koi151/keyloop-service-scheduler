# Engineering guidelines

Project-specific rules for code, tests and comments. Each rule names what enforces it:
**tool** (fails `./gradlew check`), **reviewer** (an AI reviewer following
[`review.md`](review.md), and the human reviewer), or **process**. Read only the section
for what you are writing.

## Critical invariants

The few rules whose breach costs the most. They are defined elsewhere; this list only
ranks them, so reviewers check them first.

- No two active appointments overlap on a bay, a technician or a vehicle (`spec.md`
  BR-1, BR-4, BR-7, NFR-1; `erd.md` §5.3).
- A conflict ends in the documented answer, never a 500, and only a lost race is
  retried (`system-design.md` §6.3).
- The first failing check decides the answer (`spec.md` §6.1; types in §6.2).
- A repeated key never creates a second appointment (`spec.md` BR-11;
  `system-design.md` §6.5).

## 1. Types and values

- **Parse at the edge, then trust the type.** Request DTOs are converted once, in `api`,
  into domain types that cannot hold invalid state. Example: `TimeSlot(Instant start,
  Instant end)` is a record whose compact constructor rejects `start >= end`. Code past
  that point takes a `TimeSlot`, never two loose `Instant`s. *(reviewer)*
- **Typed ids.** `BayId`, `TechnicianId`, `ServiceTypeId`… as records wrapping `UUID`, so a
  technician id cannot be passed where a bay id is expected. *(reviewer; javac once typed)*
- **Narrow early.** Once a value is known to satisfy a rule, give it a type that says so,
  as close to where the check happens as possible. A check returns the checked type, not
  `void` or `boolean`, so later code can rely on it. *(reviewer)*
- **Keep values in their holder.** Pass the `TimeSlot`, the `BayId`, the request record;
  do not pull out the raw `Instant` or `UUID` early, where the meaning is lost.
  *(reviewer)*
- **Exhaustive `switch`.** Over enums and sealed interfaces, use `switch` expressions with
  no `default`, so adding a case breaks the build where it must be handled. A method that
  picks the case and a method that handles it are easier to test than one that does both.
  *(tool: javac checks exhaustiveness; reviewer checks for `default`)*
- **No `Map<String, Object>` or raw `Object`** outside JSON parsing, and no pattern
  matching on `Object` where a sealed type or wrapper can say what the cases are. No
  casts without a comment saying why they are safe; a method that only turns its
  argument into a scalar is a cast too. *(reviewer)*
- **Current Java.** Use what Java 25 offers when it is clearer: records, sealed types,
  pattern matching and `switch` expressions, `java.time` (never `Date`/`Calendar`),
  `List.of`/`List.copyOf`, text blocks. *(reviewer)*
- **Nulls.** NullAway checks `appointment.domain` and fails the build on a possible null
  dereference there. Elsewhere, return `Optional` for "maybe absent", never `null`.
  *(tool: NullAway, scoped)*

## 2. Structure

- **Layers inside `appointment`:**
  - `api`: controllers and DTOs; only reshape data.
  - `application`: use cases and `@Transactional` boundaries.
  - `domain`: rules, no Spring or JPA imports.
  - `infrastructure`: JPA entities, repositories, SQL, constraint-violation translation.

  *(tool: ArchUnit)*
- **Features talk through public types only.** No cycles between features *(tool:
  ArchUnit)*. `appointment.infrastructure` is private to `appointment` *(tool: ArchUnit)*.
  The flat features (`catalog`, `customer`, and `resource` once it has code) keep their entities and
  repositories to themselves and hand other features read models (records) through a
  query service *(reviewer)*.
- **JPA entities stay home.** In `appointment` they live only in `infrastructure`; no
  `api` package and no other feature touches an entity of another feature.
  *(tool: ArchUnit)*
- **Immutability by default.** Records, `List.copyOf`, no setters in `domain`. Never
  return a mutable collection; a comment that promises "not modified" should be a type
  that cannot be. When state must change, change it in the use case, not deep inside
  helpers. *(reviewer)*
- **Plain methods.** A value that is the same for every call belongs to the object, not
  the parameter list. Do not pass a large object (a repository, the whole request) to
  use one field of it. *(reviewer)*
- **No process-wide side effects.** Never change the JVM default time zone or locale,
  keep no static mutable state, and never catch broadly to make an error disappear.
  *(reviewer; PMD also fails broad catches)*
- **Transactions.** In `appointment`, `@Transactional` appears only in `application`
  *(tool: ArchUnit)*; flat features may use `@Transactional(readOnly = true)` on their
  query services. The booking retry wrapper is a separate bean that is *not*
  transactional and calls the transactional attempt, so each attempt gets a fresh
  transaction. *(reviewer)*
- **One place for DB errors.** Only `infrastructure` looks at SQLState or constraint
  names (via Hibernate's `ConstraintViolationException` / `java.sql.SQLException`). The
  adapter calls `saveAndFlush`, so the violation appears inside the adapter rather than
  at commit, and throws the domain exception `SlotTakenException`. It must not catch the
  violation and return normally: the failed insert has already marked the transaction
  rollback-only, so the commit would fail with a 500. The exception ends the attempt;
  the retry wrapper catches it and tries the next pair. *(tool: ArchUnit + integration
  test)*
- **One error model.** Domain exceptions extend a small base type in `shared` that
  carries the HTTP status and a stable `type` URI; the single `@RestControllerAdvice` in
  `shared` handles that base type, as `invalid-request` the exceptions Spring throws for a
  request it cannot read or validate, and as `about:blank` everything else, so `shared` never depends on a feature. Reuse an
  existing error type before adding one. *(reviewer + integration tests)*
- **No hidden coupling.** No magic strings repeated across classes (use a constant), no
  `ThreadLocal` side channels. Two places that run the same steps and must change
  together share one implementation. Do not merge code that merely looks alike when the
  copies serve different reasons, or when they sit close together (distinct literals
  inside one test class are fine). *(reviewer)*
- **Configuration** is `@ConfigurationProperties` records with `@Validated`, so a bad value
  fails at startup, not on the first request. *(reviewer + Spring)*
- **Logging.** One stable event name plus key=value context, e.g.
  `booking.slot_taken bay=… technician=… attempt=2`. Never log customer personal data.
  *(reviewer)*
- **Readable names and story-like methods.** *(reviewer)*
  - A name says what a thing is or does, not how: `findVehicleOwner`, not
    `queryVehicleRepo`.
  - Use the spec's domain words (bay, technician, slot, booking). Avoid empty words:
    `data`, `info`, `manager`, `helper`, `process`, `handle`. Framework role suffixes
    such as `Controller`, `Repository`, `Config` or `Handler` (a class of
    `@ExceptionHandler` methods) are fine.
  - A boolean reads as a question: `customerExists`, `contains(slot)`.
  - No abbreviations except `id` and `url`; a lambda parameter is a word too
    (`vehicle`, not `v`).
  - A top-level method reads as a sequence of named steps at one level of abstraction;
    lookups and details move into small private methods named after the step.
  - Comments explain why, not what (§5).
- **Size and complexity** *(tool: PMD)*: the build fails when a value reaches its
  threshold: 7 parameters, 30 NCSS (roughly statements) per method or 400 per class,
  cognitive complexity 15, or `if` nesting depth 3. PMD also catches part of the
  naming rules above and of "never catch broadly"; the full rule set and its
  exclusions are in `config/pmd/ruleset.xml`, which checks `src/main` only.

## 3. Database and migrations

- Never edit an applied migration; add a new one. Flyway validates checksums on start.
  *(tool: Flyway)*
- Name every constraint explicitly; the code maps names to errors. *(reviewer)*
- Schema migrations live in `db/migration`; demo data lives in `db/seed` and loads only
  under the `demo` profile. *(process)*

## 4. Tests

- **Write the test first** from the acceptance criterion; reference it in the name or a
  `@DisplayName`, e.g. `AC-3: rejects a booking when the only qualified technician is
  busy`. *(process)*
- **End-to-end first, unit tests where the logic is tricky.** An end-to-end test (HTTP
  + real PostgreSQL via Testcontainers) catches the most bugs per test; a domain unit
  test pinpoints the cause. The booking path, conflicts and retry get thorough
  end-to-end tests; overlap and skill-matching rules also get unit tests. Testing effort
  follows risk. *(reviewer)*
- **Use a real database for anything touching SQL or constraints.** This project does
  not mock repositories in booking tests: a mock cannot reproduce an exclusion
  constraint or a race. Mockito is fine for pure collaborators. *(reviewer)*
- **Concurrency is tested, not argued.** Required cases: one bay and N parallel requests
  gives exactly one success; N bays and N qualified technicians with N parallel requests
  gives N successes, for N = 2 and for a burst (10): two requests alone do not show how
  parallel inserts wait for each other. Start threads together with a `CountDownLatch`; never
  `Thread.sleep`. *(tool: test suite)*
- **Say what is correct.** From a test's name and assertions a reader can tell the
  correct behaviour, and so why a later change that breaks it is wrong. An error test
  asserts the documented error `type`, not only the status. *(reviewer)*
- **Test behaviour, not wiring.** Do not test Spring, JPA, Jackson, Bean Validation,
  PostgreSQL or a mock's own behaviour (a hand-written fake may have tests). Assert
  outcomes (status, body, rows), not which method was called, unless that internal step
  is exactly where a costly bug would hide or too complex to trust through the outcome
  alone. *(reviewer)*
- **Test the unit you name.** A use-case test does not mostly exercise `TimeSlot`'s
  validation, and a `TimeSlot` test does not go through the use case. *(reviewer)*
- **Proportionate.** A test, with the setup it relies on, is no more complex than the
  code it checks. Effort follows the cost of a bug: many cases over a trivial rule, or
  cases that differ in ways that cannot matter, are waste. *(reviewer)*
- **No overlap.** One case per distinct rule or boundary (touching intervals, partial
  overlap, containment). Two tests that run the same scenario are merged, even when
  they assert different things. *(reviewer)*
- **Deterministic and fast.** Inject `Clock`; tests use a fixed clock. No `sleep`, no
  polling; a bounded wait on a latch is fine. *(reviewer)*
- **Isolation.** One PostgreSQL container per Spring test context. Spring caches a
  context per test configuration, so keep integration tests on the same configuration
  (`@SpringBootTest(webEnvironment = RANDOM_PORT)` with `PostgresContainer`). Then they
  share one context and one container, and each test creates and cleans its own data.
  The one deliberate exception is the demo-seed test: its `demo` profile gives it its own
  context, which keeps the seed data out of every other test's database. *(process)*
- **Coverage** is reported by JaCoCo and is not a gate. *(tool, report only)*

## 5. Comments

- **Write down only what a competent reader would not expect.** Good: why the retry is
  outside the transaction; why `23P01` means "try another pair"; why intervals are
  half-open. Bad: restating a method name, a type, a record's fields, or standard Spring
  behaviour. A test's `@DisplayName` is exempt: it states the outcome on purpose (§4).
  *(reviewer)*
- **Match the reader.** *(reviewer)*
  - *API clients* (OpenAPI texts): follow §6.
  - *Other features* (Javadoc on a type they use): the contract, what the caller gets
    and must provide. Not the steps, not the reasons for the implementation, not a
    workaround the caller should never need to know about.
  - *The same feature* (Javadoc on internal types): a summary; step-by-step detail goes
    inline, next to the statements.
  - *Inline*: why, or structure for a long block. A note about one field or parameter
    goes on its declaration.
- **Do not repeat what is one click away.** No prose list of the methods, fields or
  parameters of a type; no citing a type and then restating its documentation.
  *(reviewer)*
- **No references to temporary things** ("task 4", "for now", "from the prototype") in
  code; `TODO` markers are the exception. Point to a spec item by ID (e.g. `AC-3`, `A7`)
  instead of quoting it, except in OpenAPI texts, which carry no spec IDs (§6).
  *(reviewer)*
- **The same caveat in several places is a design smell:** fix the design rather than
  repeat the comment. *(reviewer)*

## 6. API documentation

The API is documented **code-first**: annotations on controllers and DTOs produce the
OpenAPI document, and `docs/openapi.yaml` is the committed copy reviewers read without
running the app.

- **One source, checked copy.** `OpenApiContractIT` starts the app and compares
  `/v3/api-docs.yaml` with `docs/openapi.yaml`; any difference fails `check`. Keys are
  written in sorted order (`springdoc.writer-with-order-by-keys: true`) so the comparison
  is stable. *(tool: contract test)*
- **Updating it.** When an API change is intended, regenerate the file with
  `./gradlew test --tests '*OpenApiContractIT' -Dopenapi.write=true` and commit it with
  the code. Never regenerate just to silence the test: a difference you did not intend
  is a bug. *(process + reviewer)*
- **Paths and payloads.** Prefix `/api/v1`; plural nouns for collections
  (`/api/v1/appointments`); kebab-case path segments; camelCase JSON fields; ids are
  UUID strings; instants are ISO-8601 in UTC with a `Z` suffix. *(reviewer)*
- **Every operation** has a `tags` entry naming its feature, an `operationId`
  (`bookAppointment`), a one-line `summary` in the imperative, and a `description` that
  states the behaviour a client can rely on in plain words. The OpenAPI document must
  make sense on its own: clients never see `docs/spec.md`, so it carries no spec IDs
  (`AC-n`, `BR-n`) and no links to internal documents. *(reviewer)*
- **Every response** a client can receive is listed: the success code (`201` with a
  `Location` header for a booking, `200` for an idempotent replay) and each error
  (`400`, `404`, `406`, `409`, `415`, `422`, `500`) with the
  `ProblemDetail` schema; `405` and an unknown path belong to no operation, so the
  document's introduction covers them. No undocumented status codes. *(reviewer + integration tests)*
- **Errors.** Each `ProblemDetail.type` is a stable URI of the form `/problems/<name>`
  (e.g. `/problems/slot-unavailable`). The types are defined in `docs/spec.md` →
  *Errors*; each OpenAPI error response names the types it can carry, with the meaning
  and the client action in the client's terms. *(reviewer)*
- **Schemas.** Every field has a description, says whether it is required, and carries
  `format` where one applies (`uuid`, `date-time`). Constraints a client must respect
  (lengths, patterns such as the VIN) are declared through Bean Validation, so they appear
  in the schema and are enforced by the same annotation. *(reviewer)*
- **Examples.** Each request body has one realistic example, and each error response
  has one example body. `docs/requests.http` and the README cURL commands use the same
  examples, so a reviewer can try them after replacing the date. *(reviewer)*
- **What stays out.** No table or constraint names, SQLState codes, retry counts, class
  names or other internals; describe what the client sees, not how it is produced.
  *(reviewer)*

## 7. Suppressions and exceptions to these rules

- Any javac or Error Prone warning fails the build, in test code as in production code
  (`-Werror`). A check that is wrong for this project is switched off in
  `build.gradle.kts` with its reason, never left to warn. *(tool: javac)*
- Every `@SuppressWarnings`, disabled Error Prone check, or ArchUnit exception carries a
  one-line reason next to it. *(reviewer)* A PMD finding is suppressed on the
  element, with `@SuppressWarnings("PMD.<RuleName>")` and that reason; only an exclusion
  that holds for a whole kind of class (such as JPA entities) goes into
  `config/pmd/ruleset.xml`, with its reason there.
- Repeating the same suppression means the rule or the design is wrong. Raise it instead
  of adding another one. *(reviewer)*
- A shortcut taken on purpose (out of scope, time-boxed) goes into "Known limitations" in
  `docs/system-design.md`, not only into a code comment, so the debt is visible in one
  place. *(process)*
