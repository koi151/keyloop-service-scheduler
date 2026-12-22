# Specification — Unified Service Scheduler

What the system must do. This document changes only when requirements change. How it
is built is in [`system-design.md`](system-design.md) and [`tasks.md`](tasks.md); the
data model is in [`erd.md`](erd.md).

Core requirements:

| ID | Requirement |
|---|---|
| R1 | A user can request an appointment for a specific vehicle, service type and dealership at a desired time. |
| R2 | Before confirming, the system checks that both a ServiceBay and a qualified Technician are available for the entire duration of the service. |
| R3 | On success, the system persists an Appointment linking the customer, vehicle, technician and service bay. |

---

## 1 Purpose

Provide a backend REST API that books vehicle service appointments at a dealership and
confirms a booking only when a service bay and a qualified technician are both free for
the whole service, even when many requests for the same slot arrive at once. The client
side is mocked (OpenAPI document, cURL examples, `requests.http`). Where the requirements are
ambiguous, the choices made are listed as assumptions A1–A14 in
[`system-design.md` Section 10](system-design.md#10-assumptions).

## 2 Scope

**In scope**

- Creating an appointment (R1–R3) and reading it back by id.
- Availability of bays and technicians, technician skills, dealership opening hours and
  time zones.
- Correct behaviour under concurrent requests; safe client retries.
- Reference data (dealerships, service types, skills, bays, technicians, customers,
  vehicles) loaded by a demo seed; the API only reads it.

**Out of scope**

- Cancelling, rescheduling or listing appointments; suggesting free slots.
- Technician shifts and leave, bay capabilities, public holidays, buffer time.
- Authentication, authorisation, user management, notifications, payments.
- Administration APIs for reference data.

Candidates for later are listed in
[`system-design.md` Section 13](system-design.md#13-future-work).

## 3 Capabilities

| ID | Capability |
|---|---|
| C1 | A client books an appointment for a vehicle, a service type and a dealership at a chosen start time. |
| C2 | A booking is confirmed only if one service bay and one qualified technician of that dealership are both free for the whole interval `[start, end)`, where `end = start + service duration`. |
| C3 | A confirmed booking is stored as one appointment linking customer, vehicle, service type, dealership, technician and service bay, and can be read back. |
| C4 | A client can retry a booking safely: with the same `Idempotency-Key` and body it gets the original appointment instead of a second one. |
| C5 | Every failure returns a clear, stable error (RFC 9457 problem details). When the request itself was understood, its type tells the client what to do next. |

**Traceability.**

| Capability | R1 | R2 | R3 |
|---|---|---|---|
| C1 | ✔ | | |
| C2 | | ✔ | |
| C3 | | | ✔ |
| C4 | ✔ | | ✔ |
| C5 | ✔ | ✔ | |

## 4 Booking rules

| ID | Rule |
|---|---|
| BR-1 | An appointment occupies the half-open interval `[start, end)` with `end = start + duration_minutes` of the service type. Two intervals overlap only if `a.start < b.end` and `b.start < a.end` (strict `<`), so back-to-back appointments do not overlap. |
| BR-2 | `start` must be strictly later than the current time of the server. |
| BR-3 | The whole interval must lie inside one opening window of the dealership, in the dealership's local time: start and end on the same local date, `opens_at ≤ local start` and `local end ≤ closes_at`. A weekday without a window is closed. |
| BR-4 | One service bay and one technician of the requested dealership must both be free for the same whole interval. Free means no active (not cancelled) appointment overlapping it. |
| BR-5 | The technician must hold every skill the service type requires. If it requires none, every technician of the dealership qualifies. |
| BR-6 | The vehicle must belong to the customer in the request. |
| BR-7 | A vehicle never has two overlapping active appointments. |
| BR-8 | Among free pairs, the system picks the one with the lowest bay code, then the lowest technician code. |
| BR-9 | If the chosen pair is taken by a concurrent request, the system tries the next free pair; at most 3 attempts per request, then the slot is reported unavailable. Requests for the same dealership that arrive together must not make each other fail: as long as a free pair is left for a request, it is booked. |
| BR-10 | Request instants must carry an explicit offset (`Z` or `±hh:mm`); a local time without offset is invalid. Instants are stored in UTC and returned in UTC with `Z`. They have microsecond precision: finer digits in a request are cut off before anything else looks at the instant, so every response shows the same value. |
| BR-11 | `Idempotency-Key`, when present, is 1–255 characters. Outcomes are in the table below. Two bodies are "the same" when their five fields are equal after normalisation: ids compared case-insensitively, `startAt` compared as an instant (so `10:00+01:00` equals `09:00Z`). Only successful bookings are remembered. |
| BR-12 | `start` must be at most one calendar year (in UTC) later than the current time of the server. |

**BR-11 outcomes.**

| Situation | Result |
|---|---|
| No appointment has this key | Normal booking; the key is stored with the new appointment. |
| An appointment has this key, same body | 200 with that appointment and its `Location`; nothing new is created. |
| An appointment has this key, different body | 422 `idempotency-key-reused`. |
| An earlier request with this key failed | Nothing was stored; the request is processed as new. |
| Two requests with the same key and body arrive together | One appointment is created; one response is 201, the other 200, both with the same appointment. The second never gets a 409 for the slot or vehicle its twin just took. |
| Two requests with the same key and different bodies arrive together | At most one appointment is created; the other request gets 422 `idempotency-key-reused`, or its own 409 if the first one failed too. |

## 5 Acceptance criteria

Unless stated otherwise, "the test dealership" is open Monday–Friday 08:00–18:00 local
time and closed at weekends (tests set up their own data; the demo seed also opens on
Saturday morning), and times below are local to it.

| ID | Given | When | Then | Covers |
|---|---|---|---|---|
| AC-1 | A free bay and a free qualified technician on a future Monday at 10:00 | the client books a 60-minute service at 10:00 | 201 Created; `Location: /api/v1/appointments/{id}`; the body has the appointment id, bay, technician, `startAt` and `endAt` (UTC, `Z`) and status `CONFIRMED`; one row is stored | C1, C2, C3; BR-1, BR-4 |
| AC-2 | Every bay of the dealership is booked from 10:00 to 11:00 | the client books at 10:00 | 409 `slot-unavailable`; nothing stored | C2, C5; BR-4 |
| AC-3 | A bay is free, but the only technician holding `BRAKES` is booked | the client books a brake service at that time | 409 `slot-unavailable` | C2, C5; BR-4, BR-5 |
| AC-4 | Two technicians are free, only the second holds the required skill | the client books | 201 with the second technician | C2; BR-5 |
| AC-5 | One bay and one qualified technician; N parallel requests (different vehicles) for the same slot | all are sent at once | exactly one 201; N−1 get 409 `slot-unavailable`; no 5xx; exactly one row stored | C2; BR-4, BR-9 |
| AC-6 | Two bays and two qualified technicians | two parallel requests for the same slot | both 201, with different bays and different technicians | C2; BR-4, BR-9 |
| AC-7 | Two free pairs | the client books | the pair with the lowest bay code, then lowest technician code, is used | C2; BR-8 |
| AC-8 | Every attempt loses its race (test double) | the client books | after 3 attempts, 409 `slot-unavailable` | C2, C5; BR-9 |
| AC-9 | The vehicle already has an appointment 10:00–11:00 | the client books the same vehicle at 10:30, at the same or another dealership | 409 `vehicle-already-booked`; no retry | C5; BR-7 |
| AC-10 | Bay and technician are booked 09:00–10:00 | the client books at 10:00 | 201 (touching intervals do not overlap) | C2; BR-1 |
| AC-11 | — | the client books at 17:30 a 60-minute service (ends after closing), or on a Sunday | 400 `outside-opening-hours` | C5; BR-3 |
| AC-12 | — | the client books a start time in the past | 400 `start-not-in-future` | C5; BR-2 |
| AC-13 | The vehicle belongs to another customer | the client books | 400 `vehicle-not-owned` | C5; BR-6 |
| AC-14 | — | the request names an unknown customer, vehicle, service type or dealership id | 404 `not-found` naming the resource | C5 |
| AC-15 | — | the body is malformed, a field is missing, an id is not a UUID, `startAt` has no offset, or the key is empty or too long | 400 `invalid-request` naming the invalid fields (Section 6.2) | C5; BR-10, BR-11 |
| AC-16 | A booking was created with key K | the same body is sent again with key K | 200 with the same appointment (same id, same `Location`); no new row | C4; BR-11 |
| AC-17 | A booking was created with key K | a different body is sent with key K | 422 `idempotency-key-reused`; nothing stored | C4, C5; BR-11 |
| AC-18 | — | two identical requests with the same key are sent in parallel | one appointment is stored; one response is 201, the other 200, both with the same id; no 409 and no 5xx | C4; BR-11 |
| AC-19 | An appointment exists | the client reads `GET /api/v1/appointments/{id}`; or an unknown id | 200 with the appointment; or 404 `not-found` | C3, C5 |
| AC-20 | A request with key K failed with 409 (nothing stored) | a request for another start time is sent with key K | it is processed as a new booking (201), not rejected as a reused key | C4; BR-11 |
| AC-21 | 10 free bays and 10 free technicians, or 10 free bays and 5 qualified among 10 technicians | as many parallel requests as there are free qualified technicians, for different vehicles, ask for the same slot | all get 201 without waiting for seconds, each with its own bay and its own qualified technician | C2; BR-4, BR-5, BR-9 |
| AC-22 | One free pair | two parallel requests without a key book the same vehicle for the same slot | one 201; the other 409 `vehicle-already-booked`, not `slot-unavailable` | C5; BR-7, Section 6.1 |
| AC-23 | — | the client books a start later than one year from now, however far away | 400 `start-too-far-ahead`; a start exactly one year from now is accepted | C5; BR-12 |
| AC-24 | — | the client books with nanoseconds in `startAt`, then reads the appointment, then repeats the request with the same key and the same start cut to microseconds | all three answers show the same `startAt`; the repeat is a replay (200) | C3, C4; BR-10, BR-11 |
| AC-25 | — | the client uses an unknown path, an unsupported method or media type, or accepts no JSON; or the server fails unexpectedly | 404, 405, 415, 406 or 500 as problem details (Section 6.2); the log line with the stack trace of a 500 carries the request id and the trace id, and the body shows no internal detail | C5; NFR-3 |

## 6 Errors

### 6.1 Order of checks

A request that breaks several rules gets the answer of the first failing check, in this
order:

1. **Request shape**: malformed body, missing field, invalid UUID, `startAt` without
   offset, invalid `Idempotency-Key` → 400 `invalid-request`.
2. **Idempotency**, if a key is sent (BR-11) → 200 replay or 422
   `idempotency-key-reused`.
3. **Existence**, checked in this order: dealership, service type, customer, vehicle → 404
   `not-found` naming the first one missing.
4. **Booking rules**, checked in this order: start in the future (BR-2), at most
   one year ahead (BR-12), inside one opening window (BR-3), vehicle owned by the customer (BR-6) → 400 with the matching
   type.
5. **Vehicle already booked** in the interval (BR-7) → 409 `vehicle-already-booked`.
6. **Availability** (BR-4, BR-5, BR-8, BR-9) → 201, or 409 `slot-unavailable`.

### 6.2 Error types

All errors use RFC 9457 problem details (`application/problem+json`) with `type`,
`title`, `status`, `detail` and, where useful, extra members. Types are stable; titles
and details may change.

| Type URI | HTTP | When | Client action |
|---|---|---|---|
| `/problems/invalid-request` | 400 | Malformed JSON, missing field, invalid UUID, timestamp without offset, invalid `Idempotency-Key`. Extra member `errors`: list of `{field, message}`, where `field` is the property, path parameter or header name, or `body` when the body is not a JSON object. Every missing field is listed; when a value cannot be parsed (an id that is not a UUID, `startAt` without offset), parsing may stop there, so `errors` may name only that field. | Fix the request; do not retry it unchanged. |
| `/problems/outside-opening-hours` | 400 | The interval is not inside one opening window (BR-3), including closed days. | Choose another time. |
| `/problems/start-not-in-future` | 400 | The start is not later than now (BR-2). | Choose a later time. |
| `/problems/start-too-far-ahead` | 400 | The start is more than one year from now (BR-12). | Choose an earlier time. |
| `/problems/vehicle-not-owned` | 400 | The vehicle does not belong to the customer (BR-6). | Fix the customer or vehicle. |
| `/problems/not-found` | 404 | A referenced customer, vehicle, service type or dealership, or the requested appointment, does not exist. Extra members `resource`, `id`. | Fix the id. |
| `/problems/slot-unavailable` | 409 | No free (bay, qualified technician) pair for the interval, or 3 attempts lost to concurrent bookings (BR-4, BR-5, BR-9). | Choose another time or dealership. Retrying the same request is allowed but will usually fail again. |
| `/problems/vehicle-already-booked` | 409 | The vehicle already has an overlapping active appointment (BR-7). | Pick another time, or keep the existing appointment. |
| `/problems/idempotency-key-reused` | 422 | The key was already used with a different body (BR-11). | Use a new key for a new request. |
| `about:blank` | 404, 405, 406, 415, 500 | The HTTP status says it all: no such path, method not supported (`Allow` lists the supported ones), no acceptable representation, unsupported request media type (`Accept` lists the supported ones), or an unexpected failure. | 4xx: fix the call. 500: a booking may be sent again safely with its `Idempotency-Key`; quote the `X-Request-Id` when reporting it. |

Five 400 types rather than one: each asks the client for a different action (fix a
programming error, pick a later, an earlier or another time, fix the vehicle); a single
type would force clients to parse the message. `about:blank` is what RFC 9457 defines for
a problem that means no more than its status code. The body of a 500 has no internal
details. Requests that are not valid HTTP (for example headers over the size limit) are
refused by the web server before the application and have no problem body.

## 7 API summary

| Method and path | Purpose | Success |
|---|---|---|
| `POST /api/v1/appointments` | Book an appointment (C1–C5). Optional header `Idempotency-Key`. | 201 Created with `Location`; 200 on an idempotent replay |
| `GET /api/v1/appointments/{id}` | Read one appointment (C3). | 200 |

Request body of the POST: `customerId`, `vehicleId`, `serviceTypeId`, `dealershipId`
(UUIDs) and `startAt` (ISO-8601 instant with offset). Full schemas, examples and error
bodies are in `docs/openapi.yaml`, generated from the code (springdoc) and checked by a
contract test.

## 8 Non-functional requirements

| ID | Requirement |
|---|---|
| NFR-1 | **No double booking under concurrency.** No two active appointments may overlap on the same bay, technician or vehicle, whatever the number of parallel requests or application instances. Guaranteed by database exclusion constraints, verified by concurrency tests on real PostgreSQL (AC-5, AC-6, AC-18, AC-21, AC-22). |
| NFR-2 | **Latency.** Assumption A14, measured by a timed run and reported in the README: p95 of `POST /api/v1/appointments` under 300 ms at 20 concurrent clients on one instance with a local database, all booking different slots of one dealership. |
| NFR-3 | **Observability.** Every response carries an `X-Request-Id`; logs are structured JSON with that id; metrics count bookings by outcome and attempts per booking and measure latency; health is exposed at `/actuator/health`. Details in `system-design.md` Section 8. |
| NFR-4 | **Data integrity.** Bays and technicians of an appointment belong to its dealership, and the vehicle to its customer, enforced by the database. |
| NFR-5 | **Reproducibility.** `./gradlew check` builds and runs all tests (including PostgreSQL via Testcontainers); `docker compose up` runs the app with demo data. |
