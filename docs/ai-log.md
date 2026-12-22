# AI Collaboration Log

This log records the cases where an AI proposal in this project was wrong or changed:
what was proposed, who proposed it, how the problem was caught, how it was fixed, and
where the fix now lives. Its purpose is to show how AI output was directed and
verified, not just accepted.

**Roles.**

- **Main agent:** Claude (Claude Code), the only agent that makes decisions in this
  project, always with the author's confirmation.
- **External reference model:** a second, non-Claude model (Gemini) whose critiques were read as
  input. It informed decisions; it never made them.
- **Review subagent:** a separate Claude instance started only to review a draft, without
  the main agent's reasoning, so its read is independent.
- **Final reviews** (entries 20 to 24): two independent AI reviews of the finished system,
  run outside the main agent's session.

**Summary.**

| # | Date | Title | Source of the proposal | Caught by |
|---|---|---|---|---|
| 1 | 2026-12-18 | Immediate 409 on the first database conflict | Main agent | External reference model |
| 2 | 2026-12-18 | `SELECT … FOR UPDATE SKIP LOCKED` on bay rows | External reference model | Main agent (analysis) |
| 3 | 2026-12-18 | Per-module Maven build commands | External reference model | Main agent (checked the build) |
| 4 | 2026-12-17 | `skill` in the `resource` module creates a module cycle | Initial agreement (main agent) | Main agent, while designing the ERD |
| 5 | 2026-12-19 | Infrastructure returns "slot taken" instead of throwing | Main agent (draft rule) | Review subagent |
| 6 | 2026-12-19 | Stop hook skipped the check after an in-turn commit | Main agent (draft hook) | Review subagent |
| 7 | 2026-12-19 | Savepoints replaced by one transaction per attempt | Main agent (design change) | Decision, not an error |
| 8 | 2026-12-19 | Gaps in the concurrency design and package model | Main agent (design documents) | Independent review subagent |
| 9 | 2026-12-20 | Tracing bridge without the Boot 4 tracing module | Main agent (draft build) | Main agent (checked the Boot 4 modules) |
| 10 | 2026-12-20 | Stop hook fingerprint blind to untracked files | Main agent (draft hook) | Main agent (bootstrap test of the hook) |
| 11 | 2026-12-20 | Line endings made Spotless fail on Windows | Main agent (draft `.gitattributes`) | Main agent (bootstrap test of the hook) |
| 12 | 2026-12-20 | `Write(...)` deny rules that match nothing | Main agent (draft settings) | Claude Code's own settings warning |
| 13 | 2026-12-20 | Reviewer prompts tied to Claude, the booking domain and a copy of the rules | Main agent (reviewer drafts) | Author; review subagents |
| 14 | 2026-12-20 | OpenAPI texts citing internal spec IDs | Main agent (draft guidelines) | Author, on comparing with earlier review practice |
| 15 | 2026-12-21 | Request instant accepted without an offset | Main agent (slice S2) | Code review subagent; end-to-end test |
| 16 | 2026-12-21 | PMD rule set drafted from memory | Main agent (draft rule set) | Main agent (checked the PMD docs and the code) |
| 17 | 2026-12-22 | Constraint matched on locale-dependent quotes; deadlock path untested | Main agent (slice S4) | Code and test review subagents |
| 18 | 2026-12-22 | Fingerprint tests that could not fail | Main agent (slice S6) | Test review subagent |
| 19 | 2026-12-22 | Summary log line reported 200 for an unhandled failure | Main agent (slice S7) | Code review subagent |
| 20 | 2026-12-22 | Parallel bookings refused, after seconds, while pairs were free | Main agent (design, slice S4 and its tests) | Independent review that ran bursts |
| 21 | 2026-12-22 | Wrong 409 for the loser of a race for one vehicle | Main agent (slice S5) | Independent review that ran probes |
| 22 | 2026-12-22 | "Every failure is problem details" and "every log line has the id" were not true | Main agent (slices S1, S7, README) | Independent review that ran probes |
| 23 | 2026-12-22 | Extreme and over-precise start times | Main agent (slice S2) | Independent review that ran probes |
| 24 | 2026-12-22 | Documents describing what was not built | Main agent (documents) | Independent reviews |

---

## 1. Immediate 409 on the first database conflict

- **Date:** 2026-12-18
- **Proposal and source:** the main agent's first booking design returned HTTP 409 as
  soon as the database rejected an insert with an exclusion violation.
- **How it was caught:** the external reference model pointed out that the violation only
  means *the chosen pair* was taken by a concurrent request. Another bay or technician may
  still be free, so a 409 would refuse a booking that could succeed.
- **Fix:** on a bay or technician conflict, try the next candidate (bay, technician) pair,
  bounded to 3 attempts; only then return 409.
- **Where it lives now:** `docs/system-design.md` Section 6.3 and `docs/erd.md` Table 16 (conflict
  mapping).

## 2. `SELECT … FOR UPDATE SKIP LOCKED` on bay rows

- **Date:** 2026-12-18
- **Proposal and source:** the external reference model proposed locking candidate
  `service_bay` rows with `FOR UPDATE SKIP LOCKED` to serialise bookings.
- **How it was caught:** analysis by the main agent. The lock is on the whole bay row,
  not on a time interval. Two requests for non-overlapping times on the same bay would
  still block or skip each other, producing false 409s, and the lock alone does not stop
  an overlap written by any other path.
- **Fix:** rejected. Overlaps are prevented by exclusion constraints on
  `(resource, tstzrange)`, which act per time interval.
- **Where it lives now:** `docs/system-design.md` Section 6.4 (rejected alternatives).

## 3. Per-module Maven build commands

- **Date:** 2026-12-18
- **Proposal and source:** the external reference model assumed a multi-module Maven
  build and suggested commands such as `mvn test-compile -pl <module>`.
- **How it was caught:** the main agent checked the planned project layout: it is a single
  Gradle project (a modular monolith whose modules are packages, not build modules).
- **Fix:** all build and test instructions use `./gradlew check` (and Gradle test
  filters); module boundaries are enforced by ArchUnit tests, not by the build.
- **Where it lives now:** the project's build instructions (README, `AGENTS.md`) and the CI
  workflow running `./gradlew check`.

## 4. `skill` in the `resource` module creates a module cycle

- **Date:** 2026-12-17
- **Proposal and source:** the initial agreement placed `Skill` in the `resource` module.
- **How it was caught:** while drawing the foreign keys of the ERD, the main agent saw that
  `catalog.service_type_required_skill` would reference `resource.skill` while
  `resource.service_bay` and `resource.technician` reference `catalog.dealership`. The two
  modules would depend on each other, and the planned ArchUnit no-cycle rule would fail.
- **Fix:** `skill` moved to `catalog`; `resource.technician_skill` only references it. The
  module graph is now one-directional.
- **Where it lives now:** `docs/erd.md` Section 2.3 (Figure 2) and `docs/system-design.md` decision D1.

## 5. Infrastructure returns "slot taken" instead of throwing

- **Date:** 2026-12-19
- **Proposal and source:** a draft rule by the main agent: the persistence adapter catches
  the constraint violation and returns a "slot taken" result to the caller.
- **How it was caught:** a review subagent noticed that once the violation is raised inside
  a `@Transactional` method, the transaction is already rollback-only. Returning normally
  would make Spring try to commit, which fails with `UnexpectedRollbackException`, i.e.
  HTTP 500 instead of a retry or a 409.
- **Fix:** the adapter throws `SlotTakenException` (or another domain exception), which
  ends the attempt and rolls it back. The retry loop, outside the transaction, catches it
  and starts a new attempt.
- **Where it lives now:** `docs/system-design.md` Section 6.3 and `docs/erd.md` Appendix A.2.

## 6. Stop hook skipped the check after an in-turn commit

- **Date:** 2026-12-19
- **Proposal and source:** a draft Stop hook by the main agent ran `./gradlew check` at the
  end of an agent turn only when the working tree had uncommitted changes.
- **How it was caught:** a review subagent saw that if the agent committed its changes
  during the turn, the working tree is clean, so the hook skipped the check and untested
  code could pass silently.
- **Fix:** the hook compares a fingerprint of `HEAD` plus the working-tree diff with the
  fingerprint of the last green run, and runs the check whenever they differ.
- **Where it lives now:** the project's Stop hook configuration (added in the bootstrap
  step).

## 7. Savepoints replaced by one transaction per attempt

- **Date:** 2026-12-19
- **Proposal and source:** the main agent's first design retried conflicts inside one
  transaction, using a savepoint per attempt. This entry records a design change, not an
  error.
- **Why it changed:** with Spring and JPA, savepoints are fragile. `JpaTransactionManager`
  can run nested transactions on JDBC savepoints, but rolling back to a savepoint does not
  roll back Hibernate's persistence context: the failed entity stays managed and dirty,
  and a session must not be reused after a flush failure. A fresh transaction per attempt
  also gives each candidate query a fresh view of committed data. (The first wording of
  this entry claimed savepoints were unsupported; see entry 8.)
- **Fix:** the retry loop sits outside `@Transactional` and calls a transactional attempt
  per try; the adapter uses `saveAndFlush` so violations surface inside the attempt.
- **Where it lives now:** `docs/system-design.md` Sections 6.3–6.4 and decision D11.

## 8. Gaps in the concurrency design and package model

- **Date:** 2026-12-19
- **Proposal and source:** the main agent's design documents (`system-design.md`,
  `spec.md`, `tasks.md`).
- **How it was caught:** an independent review subagent, given the documents but not the
  main agent's reasoning, found:
  - two concurrent requests with the same key: the loser could answer 409 from the
    vehicle pre-check or an empty candidate query before ever re-reading the key;
  - deadlocks: two inserts can wait on each other across the bay and technician
    constraints; PostgreSQL aborts one with `40P01`, which Spring raises as a locking
    failure, not a data-integrity exception, so it would have become a 500;
  - the package model in the design (four layers in every module, an `api` package of
    interfaces per module) contradicted the project's agent rules;
  - the savepoint argument wrongly said `JpaTransactionManager` cannot do nested
    transactions.
- **Fix:** for a keyed request, every 409 path re-reads the key first; `40P01` and
  `40001` count as a lost race; only `appointment` is layered, the other modules are flat
  packages exposing read services; the savepoint reasoning now names the persistence
  context problem.
- **Where it lives now:** `docs/system-design.md` Sections 3, 6.3–6.5; `docs/spec.md`
  BR-11, AC-5, AC-18; `docs/tasks.md` S0, S4, S6.

## 9. Tracing bridge without the Boot 4 tracing module

- **Date:** 2026-12-20
- **Proposal and source:** the draft build added only `io.micrometer:micrometer-tracing-bridge-otel`,
  as in Spring Boot 3.
- **How it was caught:** while pinning versions, the main agent listed the Spring Boot
  4.2.1 modules on Maven Central: tracing auto-configuration now lives in
  `spring-boot-micrometer-tracing-opentelemetry`, so the bridge alone would have
  configured no tracer.
- **Fix:** the build adds `spring-boot-micrometer-tracing-opentelemetry` next to the
  bridge.
- **Where it lives now:** `build.gradle.kts`.

## 10. Stop hook fingerprint blind to untracked files

- **Date:** 2026-12-20
- **Proposal and source:** the draft Stop hook (after entry 6) fingerprinted
  `HEAD` + `git status --porcelain` + `git diff HEAD`.
- **How it was caught:** running the hook by hand during bootstrap. Before the first
  commit `git diff HEAD` fails; and after a green run, editing the content of an
  untracked file (every new class until it is committed) leaves the fingerprint
  unchanged, so the hook skipped the check while the code failed Spotless.
- **Fix:** fingerprint the whole working tree (tracked and untracked, minus
  `.gitignore`) with `git add -A` + `git write-tree` into a throwaway index. Tested by
  hand: skip when unchanged, run on edits inside untracked files, send-back cap, real
  index untouched. A review subagent then asked for a `trap` that removes the temporary
  index if the hook is killed, and for no `last-passed` record when no fingerprint could
  be computed; both were added.
- **Where it lives now:** `.claude/hooks/run-check.sh`, applied by the author (the file
  is outside what agents may edit).

## 11. Line endings made Spotless fail on Windows

- **Date:** 2026-12-20
- **Proposal and source:** the draft `.gitattributes` set `* text=auto` and LF only for
  `*.sh` and `gradlew`.
- **How it was caught:** the hook test above. With `core.autocrlf=true` (Git for Windows
  default) Spotless expects CRLF in the working tree, so a Java file written with LF (as
  agents write them) failed `spotlessCheck`, while CI on Linux expects LF.
- **Fix:** `* text=auto eol=lf` (CRLF only for `*.bat`), so every checkout and every
  writer agrees on LF.
- **Where it lives now:** `.gitattributes`.

## 12. `Write(...)` deny rules that match nothing

- **Date:** 2026-12-20
- **Proposal and source:** the draft `.claude/settings.json` denied both `Edit(path)` and
  `Write(path)` for the protected files.
- **How it was caught:** Claude Code warned at start-up that `Write(path)` is not matched
  by file permission checks and that `Edit(path)` rules cover all file-editing tools.
- **Fix:** drop the three `Write(...)` entries. After the change, a `Write` into
  `.github/workflows/` was still blocked by the `Edit` rule alone, so protection is
  unchanged.
- **Where it lives now:** `.claude/settings.json`, applied by the author (the file is
  outside what agents may edit).

## 13. Reviewer prompts tied to Claude, the booking domain and a copy of the rules

- **Date:** 2026-12-20
- **Proposal and source:** the main agent split review into three Claude subagents
  (code, tests, docs). Each one held its own long checklist: booking checks (conflict
  mapping, idempotency, concurrency tests) and a restatement of most of
  `engineering-guidelines.md`.
- **How it was caught:** the author asked what happens with a model other than Claude,
  and why a business term ("Booking correctness") sat in a reviewer that agents may not
  edit. Review subagents then found that the drafts had also missed untracked files and
  idempotency, and that they repeated the guidelines nearly line by line, so the two
  would drift apart.
- **Fix:** rules live only in `engineering-guidelines.md`, led by a short
  *Critical invariants* list that points to the spec and design. The review method lives
  in `docs/review.md`, which any model can follow and which holds no rules and no
  business terms. The three files in `.claude/agents/` are thin wrappers that point to it.
- **Where it lives now:** `docs/review.md`; `docs/engineering-guidelines.md`
  (*Critical invariants*, §1, §2, §4, §5); `.claude/agents/*-reviewer.md`; `AGENTS.md`
  step 6.

## 14. OpenAPI texts citing internal spec IDs

- **Date:** 2026-12-20
- **Proposal and source:** the draft guidelines asked every OpenAPI operation to cite spec
  items by ID (`BR-n`, `AC-n`) and each error response to link to `spec.md`.
- **How it was caught:** while comparing the reviewer rules with review practice used
  before, the author asked what those IDs give a client. They give nothing: API clients
  read the OpenAPI document or Swagger UI and never see `spec.md`.
- **Fix:** OpenAPI texts describe behaviour in the client's terms, carry no spec IDs and
  no links to internal documents, and each error response names its error types with
  their meaning and the client action. Traceability to the spec stays in test names and
  code comments.
- **Where it lives now:** `docs/engineering-guidelines.md` §5 and §6.

## 15. Request instant accepted without an offset

- **Date:** 2026-12-21
- **Proposal and source:** in slice S2 the main agent relied on Jackson's `OffsetDateTime`
  deserializer for BR-10 and tested only a string without offset. Jackson also reads a
  JSON number as epoch seconds in UTC, so `"startAt": 1893916800` passed the shape
  check. The first fix, a global coercion rule that fails integer input for
  `OffsetDateTime`, had no effect, because the date-time deserializer does not consult
  coercion settings.
- **How it was caught:** the code reviewer asked whether numeric instants should be
  accepted; a new end-to-end test then showed the request reaching the opening-hours
  check instead of getting `invalid-request`.
- **Fix:** `startAt` is read by a small deserializer that accepts only an ISO-8601
  string with an offset; `rejectsStartGivenAsNumber` covers the case.
- **Where it lives now:** `appointment/api/OffsetDateTimeText.java`,
  `RejectBookingIT`.

## 16. PMD rule set drafted from memory

- **Date:** 2026-12-21
- **Proposal and source:** the main agent's first PMD proposal included rules deprecated
  in PMD 7 (`UnnecessaryLocalBeforeReturn`, `AvoidCatchingThrowable`,
  `AvoidCatchingNPE`), a `ShortVariable` / `ShortMethodName` minimum that would have
  flagged `id` and `of()`, an entity factory that kept the 9-parameter constructor it was
  meant to remove, and a wrong count of the rules it listed.
- **How it was caught:** before adoption the main agent checked each rule against the
  PMD 7 rule documentation and each threshold against the existing code; installing
  PMD 7.30.0 then showed one more rule (`AvoidCatchingGenericException`) under a
  deprecated category path. An audit of overlaps with the other gates then found 14
  rules to drop: seven that Error Prone already fails on, three that punish
  readable code (an exhaustive switch, a chain of guard clauses, checks in their
  specified order), and four that trade readability for brevity or a merged condition.
- **Fix:** deprecated rules left out with a reason, both minimums set to 2, the
  constructor replaced by `AppointmentEntity.confirmed(booking, pair)` over the
  protected no-argument constructor, the category path corrected, and the set cut from
  39 to 25 rules, each removal explained in the rule set.
- **Where it lives now:** `config/pmd/ruleset.xml`, `build.gradle.kts`,
  `appointment/infrastructure/AppointmentEntity.java`.

## 17. Constraint matched on locale-dependent quotes; deadlock path untested

- **Date:** 2026-12-22
- **Proposal and source:** the main agent's S4 translator found the violated constraint
  by looking for its name in straight double quotes in PostgreSQL's message, and tested
  deadlock and serialization failures only on exceptions it built by hand, choosing
  Spring's `CannotAcquireLockException` itself.
- **How it was caught:** the code-review subagent noted that the server translates the
  message by `lc_messages` (German uses `»…«`), so on a non-English server every
  overlap would fall through to a 500. The test-review subagent noted that the hand-built
  exception assumed the type Hibernate and Spring actually throw, so a different type
  would skip the adapter's `catch` and also end in a 500.
- **Fix:** the name is matched without the quotes; `DatabaseConflictsIT` raises
  `40P01` and `40001` from a test trigger and checks that the store throws
  `SlotTakenException` through the real JPA path.
- **Where it lives now:** `appointment/infrastructure/DatabaseConflicts.java`,
  `DatabaseConflictsIT`.

## 18. Fingerprint tests that could not fail

- **Date:** 2026-12-22
- **Proposal and source:** in slice S6 the main agent tested the idempotency fingerprint's
  normalisation (BR-11: `10:00+01:00` equals `09:00Z`, ids in any letter case) with unit
  tests that built two `BookingRequest` values and compared their fingerprints.
- **How it was caught:** the test-review subagent pointed out that `UUID.fromString`
  ignores case and `OffsetDateTime.toInstant()` already gives the same `Instant`, so the
  two requests were equal values before the fingerprint ran: the tests passed for any
  deterministic hash and checked the JDK, not the rule. The normalisation really happens
  when the JSON is parsed.
- **Fix:** the two tests were removed; `replaysOriginalAppointmentForSameKeyAndBody`
  replays over HTTP with upper-case ids and another offset and expects 200.
- **Where it lives now:** `IdempotencyIT`, `RequestFingerprintTest`.

## 19. Summary log line reported 200 for an unhandled failure

- **Date:** 2026-12-22
- **Proposal and source:** in slice S7 the main agent's interceptor took the status for
  the `booking.finished` log line from the response in `afterCompletion`.
- **How it was caught:** the code-review subagent noted that an exception no handler
  resolves (for example the database being down) still leaves status 200 at that point;
  the container answers 500 only afterwards. The one log line meant for exactly that
  case would have said `status=200`.
- **Fix:** when `afterCompletion` receives an exception, the line reports 500. The same
  review moved the SQLState-to-`deadlock` mapping from `application` into
  `infrastructure`, the only layer that reads SQLStates.
- **Where it lives now:** `appointment/api/BookingObservationInterceptor.java`,
  `appointment/infrastructure/DatabaseConflicts.java`.

## 20. Parallel bookings refused, after seconds, while pairs were free

- **Date:** 2026-12-22
- **Proposal and source:** the main agent's design let parallel attempts run freely, with
  the exclusion constraints and 3 attempts to sort them out, and rejected "application-level
  locks" because they do not hold across instances. It explained deadlocks as two inserts
  waiting on two constraints in opposite order, handled as an occasional lost race. Its concurrency tests used two
  requests for two pairs, or many requests for a single pair, and all passed.
- **How it was caught:** after the last slice, two independent reviews. The first only read
  the code: it saw that a request can be refused while a pair is free, but took that for
  lost races and proposed more attempts, which would have added more waiting. The second
  ran bursts: 10 parallel requests for 10 free pairs gave 1 to 3 bookings and took up to
  28 s, and a booking at another dealership waited up to 9 s. Every request picks the same
  lowest pair, the inserts deadlock on it, and PostgreSQL resolves each deadlock only
  after a second. Before the fix the new test showed the same: 4 of 10 booked, in 7 s.
- **Fix:** each attempt first takes a PostgreSQL advisory lock for the dealership, as a
  statement of its own before the candidate query. The same burst books 10 of 10 in 0.2 s.
  The exclusion constraints and the 3 attempts stay. The guidelines now ask for a burst
  test, because the gap was in the tests as much as in the design.
- **Where it lives now:** `docs/system-design.md` Sections 6.3 and 6.4 and D11,
  `appointment/domain/DealershipLock.java`,
  `appointment/infrastructure/SqlDealershipLock.java`,
  `appointment/application/BookingAttempt.java`, `ConcurrentBookingIT`.

## 21. Wrong 409 for the loser of a race for one vehicle

- **Date:** 2026-12-22
- **Proposal and source:** in slice S5 the main agent checked the vehicle once, before the
  attempts, and relied on the vehicle's constraint for the concurrent case.
- **How it was caught:** the review that ran probes sent the same request twice in parallel
  with one free pair, 20 times. The loser got `slot-unavailable` 19 times, although
  `spec.md` Section 6.1 puts the vehicle first: it had passed the early check, and then its
  candidate query found no pair, so the constraint was never reached. The lock of entry 20
  alone would have made that 20 of 20.
- **Fix:** the vehicle is checked inside the attempt, after taking the lock and before
  looking for a pair. The early check is gone; it had nothing left to do.
- **Where it lives now:** `appointment/application/BookingAttempt.java`,
  `ConcurrentBookingIT` (AC-22).

## 22. "Every failure is problem details" and "every log line has the id" were not true

- **Date:** 2026-12-22
- **Proposal and source:** the spec, the OpenAPI document and the README, all written by
  the main agent, said that every failure is an RFC 9457 body and that every log line of a
  request carries its id. The error handler covered only the documented 4xx.
- **How it was caught:** the review that ran probes: an unknown path, 405, 415 and 500 got
  Spring's default JSON (or an HTML page), 406 an empty body, and the stack trace of a 500
  was logged by the web server after the request id had been removed. The OpenAPI examples
  also showed an `instance` member that no response had.
- **Fix:** the handler answers every exception, with `about:blank` where the status says it
  all, and logs an unexpected one itself. `instance` is gone from the document.
- **Where it lives now:** `shared/ProblemDetailsHandler.java`, `shared/OpenApiConfig.java`,
  `docs/spec.md` Section 6.2, `ErrorResponseIT`, `BookingObservabilityIT`.

## 23. Extreme and over-precise start times

- **Date:** 2026-12-22
- **Proposal and source:** in slice S2 the main agent accepted any future `startAt` that
  Java could parse, with any precision.
- **How it was caught:** the review that ran probes: `+294277-01-04T10:00:00Z` is beyond
  what PostgreSQL can store and gave a 500; a start with nanoseconds came back unchanged
  from the POST but rounded to microseconds from the GET.
- **Fix:** a start may be at most one year ahead (BR-12, `start-too-far-ahead`), and is cut
  to microseconds when the request is read, before the fingerprint (BR-10).
- **Where it lives now:** `docs/spec.md` BR-10 and BR-12,
  `appointment/domain/BookingRules.java`, `appointment/domain/BookingRequest.java`.

## 24. Documents describing what was not built

- **Date:** 2026-12-22
- **Proposal and source:** the main agent wrote the design first and did not go back to it
  where the code turned out differently, and its README told the story more neatly than it
  happened: a `resource` module with a read service (it is an empty package), MockMvc tests
  (they use an HTTP client), an app healthcheck in Docker Compose (there was none), names in
  the booking response (it has ids), an OpenAPI document that came before the code (it is
  generated from it, since S1), one commit per slice and nothing else.
- **How it was caught:** the two independent reviews compared the documents with the code,
  the running app and the git history. The documentation reviews of each slice had looked at
  the change, not at older text that the change made wrong.
- **Fix:** the texts now say what exists; the healthcheck was added.
- **Where it lives now:** `docs/system-design.md` Sections 2, 3 and 14, `docs/erd.md`
  Section 2.3, `docs/tasks.md`, `README.md`, `docker-compose.yml`.
