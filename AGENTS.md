# AGENTS.md

Rules for any AI coding agent working in this repository. `CLAUDE.md` only imports this
file, so every agent reads the same rules.

## Project in one paragraph

Unified Service Scheduler: a Java 25 / Spring Boot 4 REST backend that books a service
appointment for a vehicle at a dealership. A booking succeeds only if one service bay and
one qualified technician are both free for the whole interval `[start, end)`. PostgreSQL
exclusion constraints are the final guard against double booking.

## Commands

| Purpose | Command |
|---|---|
| Everything (format check, compile with Error Prone, all tests, ArchUnit) | `./gradlew check` |
| Fix formatting | `./gradlew spotlessApply` |
| One test class | `./gradlew test --tests '*BookAppointmentIT'` |
| Run locally with demo data | `docker compose up --build` |

**Done** means `./gradlew check` passes. A `Stop` hook runs it at the end of any turn in
which the code changed since the last green run, committed or not; CI runs the same
command.

## Where things are

- `docs/spec.md`: what the system must do: capabilities, booking rules, acceptance
  criteria (AC-n), errors. **Source of truth.**
- `docs/tasks.md`: the build order, one slice per commit, with a checklist per slice.
- `docs/system-design.md`: architecture, concurrency handling, assumptions (A1, A2, …),
  limitations and future work.
- `docs/erd.md`: data model and constraints. `docs/openapi.yaml`: API contract.
- `docs/engineering-guidelines.md`: coding, testing and comment rules. Read the section
  that matches what you are about to write.
- `docs/ai-log.md`: record of AI mistakes and how they were caught.

Source layout (package-by-feature, root package `com.example.scheduler`):

| Package | Owns |
|---|---|
| `appointment` | Booking. Sub-packages `api`, `application`, `domain`, `infrastructure`. |
| `resource` | Service bays, technicians, technician skills. |
| `catalog` | Dealerships, opening hours, skills, service types. |
| `customer` | Customers, vehicles. |
| `shared` | Error handling (ProblemDetail), `Clock`, observability config. Owns no table. |

`src/test/.../architecture/ArchitectureTest.java` enforces the boundaries. Do not weaken it.

## How to work

1. **Read before writing.** Take the next unchecked slice in `docs/tasks.md`, read the
   spec items it covers and the ERD, then look for an existing pattern in the code before
   adding a new one.
2. **Investigate before asking.** When you still need to ask, say what you checked and
   why the question is open.
3. **Never assume silently.** If the spec is unclear or contradicts the code or a doc,
   stop and ask. Once decided, update the spec (or the assumptions in
   `system-design.md`) first, then the code.
4. **Test first.** For each task:
   - Sketch the code as a stub: types, signatures, fields and the calls between classes
     are real; only bodies with real logic are left as
     `throw new UnsupportedOperationException("TODO: <what goes here>")`. The stub
     compiles and shows how data flows and what the tests will target.
   - Write the tests from the acceptance criteria and run them to see them fail.
   - Implement until they pass, in the same turn. Red tests are a step inside a turn,
     never the state you stop in (the `Stop` hook would send you back).
5. **One slice, one commit.** The commit also ticks that slice's checklist in
   `docs/tasks.md`. Stay inside the slice. Do not add dependencies, abstractions
   or refactors nobody asked for; propose them instead.
6. **Review.** Run the `code-reviewer` subagent after each task, and earlier when you
   change a signature, a type, a substantial amount of logic, or only tests. Act on each
   finding or say why it does not apply. Its findings are advice, not orders.
7. **Log mistakes.** When an AI proposal turns out wrong in a way that matters, add an
   entry to `docs/ai-log.md`: what was proposed, how it was caught, the fix.

## Read before you change

The rules live in the documents below, once. This file only says where; if it ever
seems to disagree with them, they win and this file is out of date.

| Before you change… | Read |
|---|---|
| Booking: availability, double-booking protection, conflict retry, time intervals, time zones | `docs/spec.md` → *Booking rules*, then `docs/system-design.md` → *Concurrency and conflict handling* |
| Tables, constraints, migrations, seed data | `docs/erd.md`, then `docs/engineering-guidelines.md` → *Database and migrations* |
| An endpoint, a status code or an error body | `docs/openapi.yaml`, then `docs/engineering-guidelines.md` → *API documentation* and *Structure* (error model) |
| Java code of any kind | `docs/engineering-guidelines.md`, the section for what you are writing |

One rule needs no lookup: the database's exclusion constraints are the final guard
against double booking. Never remove, weaken or bypass them.

## Files you must not change

Anything under `.claude/` (settings, hooks, the reviewer), `.github/workflows/**`, and
`src/test/**/architecture/ArchitectureTest.java`. In `build.gradle.kts` you may add
dependencies, but never relax a quality setting (compiler flags, Error Prone, NullAway,
Spotless, test inclusion) without asking first. If a gate blocks you, stop and explain why
it should change.
