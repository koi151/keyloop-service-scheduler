# Engineering guidelines

Project-specific rules for code, tests and comments. Each rule names what enforces it:
**tool** (fails `./gradlew check`), **reviewer** (the `code-reviewer` subagent and the human
reviewer), or **process**. Read only the section for what you are writing.

## 1. Types and values

- **Parse at the edge, then trust the type.** Request DTOs are converted once, in `api`,
  into domain types that cannot hold invalid state. Example: `TimeSlot(Instant start,
  Instant end)` is a record whose compact constructor rejects `start >= end`. Code past
  that point takes a `TimeSlot`, never two loose `Instant`s. *(reviewer)*
- **Typed ids.** `BayId`, `TechnicianId`, `ServiceTypeId`… as records wrapping `UUID`, so a
  technician id cannot be passed where a bay id is expected. *(tool: javac)*
- **Narrow early.** Once a value is known to satisfy a rule, give it a type that says so,
  as close to where the check happens as possible. *(reviewer)*
- **Exhaustive `switch`.** Over enums and sealed interfaces, use `switch` expressions with
  no `default`, so adding a case breaks the build where it must be handled. A method that
  picks the case and a method that handles it are easier to test than one that does both.
  *(tool: javac)*
- **No `Map<String, Object>` or raw `Object`** outside JSON parsing. No casts without a
  comment saying why they are safe. *(reviewer)*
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
  The flat features (`resource`, `catalog`, `customer`) keep their entities and
  repositories to themselves and hand other features read models (records) through a
  query service *(reviewer)*.
- **JPA entities stay home.** In `appointment` they live only in `infrastructure`; no
  `api` package and no other feature touches an entity of another feature.
  *(tool: ArchUnit)*
- **Immutability by default.** Records, `List.copyOf`, no setters in `domain`. When state
  must change, change it in the use case, not deep inside helpers. *(reviewer)*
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
  `shared` handles that base type only, so `shared` never depends on a feature. Reuse an
  existing error type before adding one. *(reviewer + integration tests)*
- **No hidden coupling.** No magic strings repeated across classes (use a constant), no
  `ThreadLocal` side channels. Do not merge code that merely looks alike when the copies
  serve different reasons. *(reviewer)*
- **Configuration** is `@ConfigurationProperties` records with `@Validated`, so a bad value
  fails at startup, not on the first request. *(tool: Spring)*
- **Logging.** One stable event name plus key=value context, e.g.
  `booking.slot_taken bay=… technician=… attempt=2`. Never log customer personal data.
  *(reviewer)*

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
  gives exactly one success; two bays and two qualified technicians with two parallel
  requests gives two successes. Start threads together with a `CountDownLatch`; never
  `Thread.sleep`. *(tool: test suite)*
- **Test behaviour, not wiring.** Do not test Spring, JPA, Jackson or a mock's own
  behaviour. Assert outcomes (status, body, rows), not which method was called, unless
  that internal step is exactly where a costly bug would hide. *(reviewer)*
- **Proportionate.** A test is no more complex than the code it checks. No near-duplicate
  scenarios; one case per distinct rule or boundary (touching intervals, partial overlap,
  containment). *(reviewer)*
- **Deterministic time.** Inject `Clock`; tests use a fixed clock. *(reviewer)*
- **Isolation.** One shared PostgreSQL container for the suite; each test creates and
  cleans its own data. *(process)*
- **Coverage** is reported by JaCoCo and is not a gate. *(tool, report only)*

## 5. Comments

- **Write down only what a competent reader would not expect.** Good: why the retry is
  outside the transaction; why `23P01` means "try another pair"; why intervals are
  half-open. Bad: restating a method name, a type, a record's fields, or standard Spring
  behaviour. *(reviewer)*
- **Match the reader.** Javadoc on a type other features use says how to use it; comments
  inside an implementation say how it works. API descriptions follow §6. *(reviewer)*
- **No references to temporary things** ("task 4", "for now", "from the prototype") in
  code. Point to a spec item by ID (e.g. `AC-3`, `A7`) instead of quoting it. *(reviewer)*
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
  states the behaviour a client can rely on, citing spec items by ID. *(reviewer)*
- **Every response** a client can receive is listed: the success code (`201` with a
  `Location` header for a booking, `200` for an idempotent replay) and each error
  (`400`, `404`, `409`, `422`) with the
  `ProblemDetail` schema. No undocumented status codes. *(reviewer + integration tests)*
- **Errors.** Each `ProblemDetail.type` is a stable URI of the form `/problems/<name>`
  (e.g. `/problems/slot-unavailable`). The list of types and their meaning lives in
  `docs/spec.md` → *Errors*; the OpenAPI description of each error response links to it.
  *(reviewer)*
- **Schemas.** Every field has a description, says whether it is required, and carries
  `format` where one applies (`uuid`, `date-time`). Constraints a client must respect
  (lengths, patterns such as the VIN) are declared through Bean Validation, so they appear
  in the schema and are enforced by the same annotation. *(reviewer)*
- **Examples.** Each request body has one realistic example, and each error response
  has one example body. `docs/requests.http` and the README cURL commands use the same
  examples, so a reviewer can try them as written. *(reviewer)*
- **What stays out.** No table or constraint names, SQLState codes, retry counts, class
  names or other internals; describe what the client sees, not how it is produced.
  *(reviewer)*

## 7. Suppressions and exceptions to these rules

- Every `@SuppressWarnings`, disabled Error Prone check, or ArchUnit exception carries a
  one-line reason next to it. *(reviewer)*
- Repeating the same suppression means the rule or the design is wrong. Raise it instead
  of adding another one. *(reviewer)*
- A shortcut taken on purpose (out of scope, time-boxed) goes into "Known limitations" in
  `docs/system-design.md`, not only into a code comment, so the debt is visible in one
  place. *(process)*
