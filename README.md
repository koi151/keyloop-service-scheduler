# Unified Service Scheduler

REST backend that books a service appointment at a dealership only when a service bay and
a qualified technician are both free for the whole interval. PostgreSQL exclusion
constraints are the final guard against double booking. Design documents are in
[`docs/`](docs/), starting with [`docs/spec.md`](docs/spec.md) and
[`docs/system-design.md`](docs/system-design.md).

## Prerequisites

- JDK 25 (Gradle finds a local install or downloads one through the toolchain resolver;
  Gradle itself may run on JDK 17+).
- Docker (Testcontainers in the tests, and Docker Compose for a local run).

## Build, test, run

```bash
./gradlew check                 # format check, Error Prone + NullAway, PMD, all tests, ArchUnit
./gradlew spotlessApply         # fix formatting
docker compose up --build       # app + PostgreSQL 16 with the demo profile, on :8080
curl localhost:8080/actuator/health
curl localhost:8080/actuator/prometheus   # booking_requests_total, booking_attempts_count/_sum, booking_conflicts_total, ...
docker compose down
```

## AI Collaboration Narrative

_To be written._
