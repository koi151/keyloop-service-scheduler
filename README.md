# Unified Service Scheduler

REST backend that books a service appointment at a dealership only when a service bay and
a qualified technician are both free for the whole interval. PostgreSQL exclusion
constraints are the final guard against double booking. Design documents are in
[`docs/`](docs/), starting with [`docs/spec.md`](docs/spec.md) (what the system must do)
and [`docs/system-design.md`](docs/system-design.md) (how, and why).

## Prerequisites

- JDK 25 (Gradle finds a local install or downloads one through the toolchain resolver;
  Gradle itself may run on JDK 17+).
- Docker (Testcontainers in the tests, and Docker Compose for a local run).

## Build and test

```bash
./gradlew check                 # format check, Error Prone + NullAway, PMD, all tests, ArchUnit
./gradlew spotlessApply         # fix formatting
./gradlew test --tests '*BookAppointmentIT'   # one test class
```

`check` runs every test, including the integration and concurrency tests, against
PostgreSQL 16 in a Testcontainers container, so Docker must be running.

## Run with demo data

```bash
docker compose down -v          # optional: start from an empty database (see below)
docker compose up --build       # app + PostgreSQL 16, profile `demo`, on http://localhost:8080
docker compose down             # stop; add -v to drop the database volume
```

The `demo` profile loads [`R__demo_seed.sql`](src/main/resources/db/seed/R__demo_seed.sql):
one dealership in Europe/London (Mon–Fri 08:00–18:00, Sat 09:00–13:00), two bays, three
technicians with different skills, three service types, two customers with three
vehicles, and one booking: BAY-1, technician T-01 and the Golf, **09:00–10:30 on Monday
of next week**. That date is computed once, when the database is first created, and kept
in the volume. Before a demo, run `docker compose down -v` so the booking is again "next
Monday" and the requests below start from a clean state.

## Try it

[`docs/requests.http`](docs/requests.http) walks through the API in order and runs in the
IntelliJ HTTP Client or the VS Code REST Client. Set `@monday` at the top to the date of
the seeded booking (the first request shows it). On a fresh database the calls answer:

| # | Request | Status |
|---|---|---|
| 1 | Read the seeded appointment | 200 |
| 2 | Book at 09:00: BAY-1 and T-01 are taken, so BAY-2 with T-02 | 201 + `Location` |
| 3 | Book at 09:30: both bays busy | 409 `slot-unavailable` |
| 4 | The Golf at 10:00, inside its own booking | 409 `vehicle-already-booked` |
| 5 | The Golf at 10:30, the second its booking ends (`[start, end)`) | 201 |
| 6 | Oil change at 17:30, ending after closing | 400 `outside-opening-hours` |
| 7 | Body without `vehicleId` | 400 `invalid-request` |
| 8 | Unknown vehicle | 404 `not-found` |
| 9–11 | With `Idempotency-Key`: book, send again, reuse the key for another time | 201, 200 (same id), 422 `idempotency-key-reused` |
| 12–13 | `/actuator/health`, `/actuator/prometheus` | 200 |

These statuses were checked by running the file against `docker compose up --build`
from a fresh clone. The same calls with cURL (replace the date):

```bash
# Book an oil change for the Jaguar at 09:00 London time
curl -i localhost:8080/api/v1/appointments -H 'Content-Type: application/json' -d '{
  "customerId": "60000000-0000-0000-0000-000000000001",
  "vehicleId": "70000000-0000-0000-0000-000000000002",
  "serviceTypeId": "30000000-0000-0000-0000-000000000001",
  "dealershipId": "10000000-0000-0000-0000-000000000001",
  "startAt": "2026-12-28T09:00:00+00:00"}'

# Read it back (the Location header of the answer above)
curl -i localhost:8080/api/v1/appointments/<id>

# Safe retry: with a key, the first send answers 201 and the same request again 200 with
# the same appointment (here the Prius at 14:00; a key is kept only for a successful booking)
for i in 1 2; do curl -s -o /dev/null -w "%{http_code}\n" localhost:8080/api/v1/appointments \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: my-key-1' -d '{
  "customerId": "60000000-0000-0000-0000-000000000002",
  "vehicleId": "70000000-0000-0000-0000-000000000003",
  "serviceTypeId": "30000000-0000-0000-0000-000000000001",
  "dealershipId": "10000000-0000-0000-0000-000000000001",
  "startAt": "2026-12-28T14:00:00+00:00"}'; done

curl localhost:8080/actuator/health
curl localhost:8080/actuator/prometheus   # booking_requests_total, booking_attempts_count/_sum, booking_conflicts_total, ...
```

The API contract is [`docs/openapi.yaml`](docs/openapi.yaml); the running app also serves
Swagger UI at <http://localhost:8080/swagger-ui.html>. Every response carries an
`X-Request-Id`, and every log line of that request (JSON on stdout) carries the same id
and a trace id; see [`system-design.md` Section 8](docs/system-design.md#8-observability-strategy).

## Latency (NFR-2)

Target (assumption A14): p95 of `POST /api/v1/appointments` under 300 ms at 20
concurrent clients, one instance, local database, no contention.

**How it was measured.** [`tools/LatencyRun.java`](tools/LatencyRun.java) (JDK 21 or later, not part
of the build), against `docker compose up --build` after `docker compose down -v`. 20 client
threads share one `java.net.http.HttpClient`; after 200 warm-up requests they send 2,000
bookings and time each one on the client, from send to full response. Every request books
its own weekday hour, so no two requests compete for a bay, technician or vehicle; the
Prometheus counters afterwards showed one attempt per booking and no conflicts. Bookings
stay in the database, so each run starts further ahead (the last argument, `weeksAhead`);
the script times only 201 answers and reports no latency if any answer was not 201:

```bash
java tools/LatencyRun.java http://localhost:8080 20 2000 200 4     # run 1; then 60, then 120
```

**Set-up.** One laptop: Intel Core Ultra 7 255H, 32 GB RAM, Windows 11, Docker Desktop 29
(16 CPUs, 16 GB for containers). The app and PostgreSQL ran in Docker Compose, the load
generator on the host, all on the same machine.

**Result** (2026-12-22, one database, three runs of 2,000 requests, every answer 201):

| Run | p50 | p90 | p95 | p99 | max | Throughput |
|---|---|---|---|---|---|---|
| 1 (`weeksAhead` 4) | 30.4 ms | 46.3 ms | 52.9 ms | 66.2 ms | 92.8 ms | 621 req/s |
| 2 (`weeksAhead` 60) | 27.4 ms | 42.1 ms | 48.5 ms | 57.7 ms | 79.3 ms | 677 req/s |
| 3 (`weeksAhead` 120) | 28.4 ms | 41.2 ms | 46.1 ms | 59.2 ms | 79.1 ms | 663 req/s |

p95 stayed near 50 ms, well under the 300 ms target, on this machine. The numbers include
the client and the containers sharing one laptop, and they say nothing about contended
slots, where a request can take up to three attempts.

## AI Collaboration Narrative

**Who did what.** Claude, through Claude Code, was the only AI agent that wrote code or
documents in this repository or made a decision, and every decision was confirmed by me.
A second model from another vendor (Gemini) was asked for critiques of the design as an
outside reference; its answers were weighed like a colleague's comment and decided
nothing. Where the two disagreed, the decision was taken on a stated reason, not on
which model said it. [`system-design.md` Section 14](docs/system-design.md#14-how-genai-assisted-the-design)
summarises this for the design; [`docs/ai-log.md`](docs/ai-log.md) lists every case
where AI output was wrong or changed.

**Strategy: make the AI's work checkable before trusting it.**

- *Spec first.* The design documents came before any code: [`spec.md`](docs/spec.md)
  with numbered rules and acceptance criteria, [`system-design.md`](docs/system-design.md),
  [`erd.md`](docs/erd.md), [`openapi.yaml`](docs/openapi.yaml) and the engineering
  guidelines. [`AGENTS.md`](AGENTS.md) tells any agent to stop and ask when the spec is
  unclear and to update the spec before the code.
- *Small slices.* [`tasks.md`](docs/tasks.md) cut the work into nine slices (S0–S8),
  one commit each, each with a checklist tied to acceptance criteria. I reviewed and
  approved every commit before it was made.
- *Test first.* For each slice the agent wrote a compiling stub, then tests from the
  acceptance criteria, ran them red, then implemented until green.
- *Gates the agent cannot talk its way past.* A Claude Code `Stop` hook runs
  `./gradlew check` at the end of any turn in which the code changed and sends the
  agent back if it fails. The check includes Spotless, Error Prone with warnings as
  errors, NullAway on the booking domain, a PMD clean-code rule set, ArchUnit module
  rules, the OpenAPI contract test, and the concurrency tests on real PostgreSQL. CI runs
  the same command. Agents may not edit the hooks, the reviewers, the CI workflow or the
  architecture test.
- *Fresh-context review.* After each slice three Claude review subagents (code, tests,
  docs) checked the change by [`docs/review.md`](docs/review.md) without the main agent's
  reasoning, so their read was not anchored on it. Each finding was fixed or answered
  with a reason.

**Where the AI was wrong, and how it was caught** (details in
[`ai-log.md`](docs/ai-log.md)):

- The first booking design answered 409 on the first database conflict, although another
  bay or technician could still be free; the outside reference model caught it (entry 1).
- A draft rule had the persistence adapter return "slot taken" from a transaction already
  marked rollback-only, which would have produced a 500; a review subagent caught it
  (entry 5).
- An independent review of the design found that a request racing its own retry (same
  `Idempotency-Key`) could answer 409, and that PostgreSQL deadlocks were unhandled
  (entry 8).
- In code, Jackson accepted a number as `startAt`, bypassing the offset rule (entry 15);
  the conflict translator matched constraint names by quotes that the server translates
  by locale, and its deadlock test used an exception type the agent had guessed
  (entry 17); the first PMD rule set was written from memory and partly obsolete
  (entry 16); two unit tests compared values that were already equal, so they could not
  fail (entry 18); the booking summary log line would have said 200 for a request that
  failed with 500 (entry 19). Review subagents, end-to-end tests or checking the real
  documentation caught each one.
- The tooling had bugs of its own: the Stop hook once skipped the check after a commit in
  the same turn, and once ignored edits in untracked files (entries 6 and 10).

**What I take from it.** The AI was fast and thorough at drafting designs, SQL, tests
and documents, and it kept assumptions explicit. Its mistakes were plausible rather than
random: they compiled, read well and often passed the tests it had written itself. What
caught them was structure, not trust: a spec to check against, tests on real PostgreSQL,
build gates, and reviewers with a fresh context.
