# Data Model (ERD) — Unified Service Scheduler

Scope: the PostgreSQL data model of the service-appointment booking backend: eleven
tables in four modules, their fields, relationships, integrity constraints and indexes,
a DDL sketch and demo seed.

Assumptions (A-n), decisions (D-n), the booking flow, known limitations and future work
are in [`system-design.md`](system-design.md) (Sections 4, 6, 10–13). Requirements and
error types are in [`spec.md`](spec.md).

---

## 1 Terminology

**Table 1.** Terms used in this document.

| Term | Meaning |
|---|---|
| Dealership | A service workshop. Has its own time zone and opening hours per weekday. |
| ServiceBay | A physical place where a vehicle is worked on (lift, repair bay). Serves one vehicle at a time. |
| Technician | A mechanic employed at one dealership. Works on one appointment at a time. |
| Skill | A competence or certification, e.g. `BRAKES`, `EV_HV` (EV high-voltage systems). |
| ServiceType | A kind of service, e.g. oil change. Has a fixed duration and a list of required skills. |
| Qualified technician | A technician who holds **every** skill the ServiceType requires. |
| Customer / Vehicle | The customer and their vehicle. A vehicle is identified by its VIN (17 characters). |
| Appointment | A confirmed booking: links customer, vehicle, service type, dealership, one bay and one technician for a time interval. |
| Half-open interval `[start, end)` | An interval that includes its start but **not** its end. So 10:00–11:00 and 11:00–12:00 touch without overlapping. |
| `timestamptz` | PostgreSQL type for an absolute instant (normalised to UTC), independent of the server's time zone. |
| `tstzrange` | PostgreSQL range type whose bounds are `timestamptz`. The operator `&&` means "the two ranges overlap". |
| Exclusion constraint | A constraint that forbids two rows from both matching a condition, e.g. "same bay **and** overlapping time". A generalisation of UNIQUE. |
| `btree_gist` | Standard PostgreSQL extension that lets one exclusion constraint combine equality (`=` on `uuid`) with overlap (`&&` on ranges). |
| SQLState `23P01` | PostgreSQL error code raised when an exclusion constraint is violated. |
| SQLState `23505` | PostgreSQL error code raised when a UNIQUE constraint is violated. |
| `Idempotency-Key` | Optional HTTP request header chosen by the client. Sending the same request again with the same key returns the first result instead of creating a second appointment. |
| Request fingerprint | A hash of the request body, stored with the idempotency key, used to tell "same request again" from "same key reused for a different request". |
| Attempt | One try at booking a candidate pair, run in its own database transaction. |
| Slot / candidate | Slot: the requested interval `[start, start + duration)`. Candidate: a (bay, technician) pair that is free during the slot. |
| Module | A package-by-feature unit of the Spring Boot modular monolith. Each table belongs to exactly one module. |

---

## 2 ERD

### 2.1 Diagram

**Figure 1.** Entity–relationship diagram (Mermaid, renders on GitHub).

```mermaid
erDiagram
    dealership ||--o{ dealership_opening_hours : "opens on"
    dealership ||--o{ service_bay : "has"
    dealership ||--o{ technician : "employs"
    dealership ||--o{ appointment : "hosts"

    skill ||--o{ technician_skill : "held as"
    technician ||--o{ technician_skill : "holds"
    skill ||--o{ service_type_required_skill : "required as"
    service_type ||--o{ service_type_required_skill : "requires"

    customer ||--o{ vehicle : "owns"
    customer ||--o{ appointment : "books"
    vehicle ||--o{ appointment : "is serviced in"
    service_type ||--o{ appointment : "is booked as"
    service_bay ||--o{ appointment : "is reserved by"
    technician ||--o{ appointment : "is assigned to"

    dealership {
        uuid id PK
        text code UK
        text name
        text time_zone "IANA, e.g. Europe/London"
    }
    dealership_opening_hours {
        uuid dealership_id PK, FK
        smallint day_of_week PK "ISO 1=Mon .. 7=Sun"
        time opens_at "local time"
        time closes_at "local time"
    }
    skill {
        uuid id PK
        text code UK
        text name
    }
    service_type {
        uuid id PK
        text code UK
        text name
        integer duration_minutes
    }
    service_type_required_skill {
        uuid service_type_id PK, FK
        uuid skill_id PK, FK
    }
    service_bay {
        uuid id PK
        uuid dealership_id FK
        text code "unique per dealership"
        text name
    }
    technician {
        uuid id PK
        uuid dealership_id FK
        text code "unique per dealership"
        text full_name
    }
    technician_skill {
        uuid technician_id PK, FK
        uuid skill_id PK, FK
    }
    customer {
        uuid id PK
        text full_name
        text email
        text phone
    }
    vehicle {
        uuid id PK
        uuid customer_id FK
        text vin UK
        text make
        text model
        smallint model_year
    }
    appointment {
        uuid id PK
        uuid dealership_id FK
        uuid customer_id FK
        uuid vehicle_id FK
        uuid service_type_id FK
        uuid service_bay_id FK
        uuid technician_id FK
        timestamptz start_at "UTC"
        timestamptz end_at "UTC, exclusive"
        tstzrange period "generated [start_at, end_at)"
        text status "CONFIRMED or CANCELLED"
        text idempotency_key UK "nullable"
        text request_fingerprint "nullable"
        timestamptz created_at
    }
```

### 2.2 How to read the diagram

Each box is a table; each line in a box is a column (type, name, key marker). `PK` is
the primary key, `FK` a foreign key to another table, `UK` a unique value. The line ends
show cardinality: `||` means "exactly one", `o{` means "zero or more". For example
`dealership ||--o{ service_bay` reads "a dealership has zero or more bays; each bay
belongs to exactly one dealership".

The quickest way in is to start from `appointment` in the middle: it points to six
tables (dealership, customer, vehicle, service type, bay, technician). The two tables
`technician_skill` and `service_type_required_skill` are plain many-to-many join tables;
together they tell which technicians are qualified for which service types. The richer
rules (same dealership, no time overlap) cannot be drawn on an ERD; they are in
Section 5.

### 2.3 Table ownership by module

**Table 2.** Owning module (only the owner writes to the table).

| Module | Tables |
|---|---|
| `catalog` | `dealership`, `dealership_opening_hours`, `skill`, `service_type`, `service_type_required_skill` |
| `resource` | `service_bay`, `technician`, `technician_skill` |
| `customer` | `customer`, `vehicle` |
| `appointment` | `appointment` |
| `shared` | Owns no table (shared types only, e.g. error handling, `Clock`). |

`resource` is schema only: its package is an empty placeholder. The demo seed fills its
tables, and only the candidate query of `appointment` (Appendix A.1) reads them.

**Figure 2.** Dependency direction between the modules' tables, derived from the foreign
keys.

```mermaid
flowchart LR
    appointment --> resource
    appointment --> catalog
    appointment --> customer
    resource --> catalog
```

**Deviation from the initial agreement (decided, see D1).** The initial
agreement put `Skill` in the `resource` module. Then
`catalog.service_type_required_skill` would point to `resource.skill`, while
`resource.service_bay`/`technician` point to `catalog.dealership`: the two modules would
depend on each other, and the ArchUnit "no cycles between modules" rule would fail as
soon as both have code. This
document puts `skill` in `catalog` (a skill is a reference definition, like a
ServiceType); `resource.technician_skill` only references it. The result is the acyclic
graph of Figure 2.

---

## 3 Data dictionary

General conventions:

- Table and column names are `snake_case`; table names are singular.
- Primary keys are `uuid` generated by `gen_random_uuid()` (built in since PostgreSQL
  13). Reason: IDs appear in REST URLs, so they should be unguessable and should not leak
  record counts; the application can also generate an ID before writing. (Decision D9.)
- Strings use `text` (PostgreSQL gains nothing from `varchar(n)`); format limits are
  `CHECK` constraints where a real rule exists (e.g. VIN).
- Status uses `text` + `CHECK` rather than a PostgreSQL `enum`: adding a value is one
  constraint change in a Flyway migration, and JPA mapping is simpler.
- "Null = no" means `NOT NULL`.

### 3.1 `dealership` (module `catalog`)

**Table 3.** `dealership` — where bookings take place.

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `id` | `uuid` | no | PK | Dealership identifier. |
| `code` | `text` | no | UK | Short readable code (e.g. `LDN-01`), used in seeds and logs. |
| `name` | `text` | no | | Display name. |
| `time_zone` | `text` | no | | IANA time zone (e.g. `Europe/London`). Needed to interpret opening hours (A6, A7). The application validates it with `ZoneId.of`; the database cannot, because the zone list changes with tzdata updates. |

### 3.2 `dealership_opening_hours` (module `catalog`)

**Table 4.** `dealership_opening_hours` — opening hours per weekday.

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `dealership_id` | `uuid` | no | PK, FK → `dealership.id` | Dealership. |
| `day_of_week` | `smallint` | no | PK | ISO-8601 weekday: 1 = Monday … 7 = Sunday, same as `java.time.DayOfWeek.getValue()`. `CHECK 1..7`. |
| `opens_at` | `time` | no | | Opening time, dealership local time. |
| `closes_at` | `time` | no | | Closing time, local time. `CHECK opens_at < closes_at` (no window across midnight, A6) and `CHECK closes_at < '24:00'`: PostgreSQL `time` accepts `24:00`, Java `LocalTime` cannot hold it. |

**Why a separate table rather than columns on `dealership`.** The column option needs 14
columns (`mon_opens`, `mon_closes`, …) and a closed day becomes a pair of NULLs, which
breaks easily when only one of the two is NULL. A separate table has one row per open
day; a missing row is a closed day; `opens_at < closes_at` is written once. If several
windows per day are needed later (lunch break), only the primary key changes, no new
columns. Times are `time` (local wall-clock, no zone) because "opens at 08:00" is a
wall-clock rule that must stay the same across daylight-saving changes.

### 3.3 `skill` (module `catalog`)

**Table 5.** `skill` — skill catalogue.

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `id` | `uuid` | no | PK | Skill identifier. |
| `code` | `text` | no | UK | Stable code, e.g. `BRAKES`, `EV_HV`. |
| `name` | `text` | no | | Display name. |

### 3.4 `service_type` (module `catalog`)

**Table 6.** `service_type` — kinds of service.

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `id` | `uuid` | no | PK | Service type identifier. |
| `code` | `text` | no | UK | Stable code, e.g. `OIL_CHANGE`. |
| `name` | `text` | no | | Display name. |
| `duration_minutes` | `integer` | no | | Duration (A3). `CHECK > 0 AND <= 1440`: an appointment must fit in one day (A6). |

### 3.5 `service_type_required_skill` (module `catalog`)

**Table 7.** `service_type_required_skill` — skills required by each service type (many-to-many).

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `service_type_id` | `uuid` | no | PK, FK → `service_type.id` | Service type. |
| `skill_id` | `uuid` | no | PK, FK → `skill.id` | Required skill. |

The composite primary key stops a skill from being listed twice for the same service
type.

### 3.6 `service_bay` (module `resource`)

**Table 8.** `service_bay` — service bays.

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `id` | `uuid` | no | PK | Bay identifier. |
| `dealership_id` | `uuid` | no | FK → `dealership.id` | Owning dealership (A1). |
| `code` | `text` | no | UK with `dealership_id` | Bay code within the dealership, e.g. `BAY-1`. Also the stable ordering key when choosing candidates (`system-design.md` Section 6.2). |
| `name` | `text` | no | | Display name. |

Extra constraint `UNIQUE (id, dealership_id)`: logically redundant (`id` is already
unique) but required so that `appointment` can use a composite foreign key guaranteeing
"the bay belongs to the appointment's dealership" (Section 5.2).

### 3.7 `technician` (module `resource`)

**Table 9.** `technician` — technicians.

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `id` | `uuid` | no | PK | Technician identifier. |
| `dealership_id` | `uuid` | no | FK → `dealership.id` | Dealership where they work (A1). |
| `code` | `text` | no | UK with `dealership_id` | Employee code within the dealership. Stable ordering key (`system-design.md` Section 6.2). |
| `full_name` | `text` | no | | Full name. The booking response has only the technician's id. |

Also has `UNIQUE (id, dealership_id)`, for the same reason as `service_bay`.

### 3.8 `technician_skill` (module `resource`)

**Table 10.** `technician_skill` — skills held by technicians (many-to-many).

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `technician_id` | `uuid` | no | PK, FK → `technician.id` | Technician. |
| `skill_id` | `uuid` | no | PK, FK → `skill.id` | Skill held. |

### 3.9 `customer` (module `customer`)

**Table 11.** `customer` — customers.

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `id` | `uuid` | no | PK | Customer identifier. |
| `full_name` | `text` | no | | Full name, to identify the customer on an appointment. |
| `email` | `text` | yes | | Contact. Not UNIQUE, because customer identification is out of scope (A9). |
| `phone` | `text` | yes | | Contact. |

### 3.10 `vehicle` (module `customer`)

**Table 12.** `vehicle` — customer vehicles.

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `id` | `uuid` | no | PK | Vehicle identifier. |
| `customer_id` | `uuid` | no | FK → `customer.id` | Current owner (A8). |
| `vin` | `text` | no | UK | Vehicle Identification Number. `CHECK vin ~ '^[A-HJ-NPR-Z0-9]{17}$'` (17 characters, no I, O, Q; A8). |
| `make` | `text` | no | | Manufacturer, so the workshop knows what vehicle is coming. |
| `model` | `text` | no | | Model. |
| `model_year` | `smallint` | yes | | Model year. `CHECK 1900..2100`. |

Extra constraint `UNIQUE (id, customer_id)` is the target of the composite foreign key
from `appointment` (Section 5.2).

### 3.11 `appointment` (module `appointment`)

**Table 13.** `appointment` — bookings.

| Column | Type | Null | Key | Meaning |
|---|---|---|---|---|
| `id` | `uuid` | no | PK | Appointment identifier, returned to the client. |
| `dealership_id` | `uuid` | no | FK → `dealership.id` | Where the service takes place. |
| `customer_id` | `uuid` | no | composite FK (with `vehicle_id`) → `vehicle` | Customer who booked (A8). |
| `vehicle_id` | `uuid` | no | composite FK → `vehicle (id, customer_id)` | Vehicle being serviced. |
| `service_type_id` | `uuid` | no | FK → `service_type.id` | Service type. |
| `service_bay_id` | `uuid` | no | composite FK → `service_bay (id, dealership_id)` | Reserved bay. |
| `technician_id` | `uuid` | no | composite FK → `technician (id, dealership_id)` | Assigned technician. |
| `start_at` | `timestamptz` | no | | Start instant (UTC, A7). |
| `end_at` | `timestamptz` | no | | End instant, exclusive (A5). Equals `start_at + duration_minutes` at booking time. `CHECK start_at < end_at`. |
| `period` | `tstzrange` | no | | Generated column: `tstzrange(start_at, end_at, '[)')`. Input to the three exclusion constraints (Section 5.3). |
| `status` | `text` | no | | `CONFIRMED` (default) or `CANCELLED` (A10). |
| `idempotency_key` | `text` | yes | UK | Value of the `Idempotency-Key` header, if the client sent one (D2). NULL when absent; UNIQUE allows any number of NULLs. `CHECK length 1..255`. |
| `request_fingerprint` | `text` | yes | | SHA-256 (hex) of the canonical request body, computed by the application. Set if and only if `idempotency_key` is set (`CHECK`). |
| `created_at` | `timestamptz` | no | | When the row was written, default `now()`. For traceability and ordering. |

**Why store `end_at` instead of computing it from `service_type`.** If a service type's
duration changes later, existing appointments keep the interval they actually reserved.
`end_at` is a snapshot taken at booking time.

**Why `period` is a generated column rather than an expression inside the constraint.**
An exclusion constraint also accepts the expression `tstzrange(start_at, end_at, '[)')`
directly. A generated column was chosen because: (1) the expression is written once, and
both the constraint and the candidate query use the same name `period`, so one place
cannot use `'[)'` while another uses `'[]'`; (2) the DDL is easier to read. Cost: a few
dozen bytes per row, and the JPA entity does not map the column (or maps it read-only).
The application writes only `start_at` and `end_at`.

**Why both `customer_id` and `vehicle_id`.** The requirement says an appointment links
customer and vehicle. The composite foreign key `(vehicle_id, customer_id)` keeps the
two consistent (the vehicle really belongs to that customer, A8). Consequence when a
vehicle changes owner: see D8 and `system-design.md` Section 12.

**Why the idempotency columns live on `appointment` rather than in their own table.**
Only one endpoint (`POST /api/v1/appointments`) uses idempotency, and a successful request
always produces exactly one appointment. Storing the key on that row means the key and
the appointment are written in the same `INSERT`, so they can never disagree, and no
second table or clean-up job is needed. A failed request (409, 422) stores nothing, so
a client may retry a failed request with the same key. A separate table would only pay
off if more endpoints needed idempotency or if failed responses had to be replayed.

---

## 4 Relationships and cardinality

**Table 14.** Relationships, cardinality and business reason.

| # | Relationship | Cardinality | Business reason |
|---|---|---|---|
| R1 | Dealership — DealershipOpeningHours | 1 : 0..7 | At most one opening window per weekday; a missing row is a closed day (A6). |
| R2 | Dealership — ServiceBay | 1 : 0..N | A bay is a physical asset of one workshop (A1). |
| R3 | Dealership — Technician | 1 : 0..N | A technician works at one workshop (A1). |
| R4 | Technician — Skill (via `technician_skill`) | N : M | One person has many skills; one skill is held by many people. |
| R5 | ServiceType — Skill (via `service_type_required_skill`) | N : M | A service may need several skills; a skill is used by many services (A4). |
| R6 | Customer — Vehicle | 1 : 0..N | A customer may own several vehicles; a vehicle has exactly one current owner (A8). |
| R7 | Vehicle — Appointment | 1 : 0..N | A vehicle is serviced many times over its life, but no two active appointments of one vehicle overlap: it cannot be in two bays at once (D3). |
| R8 | Customer — Appointment | 1 : 0..N | Records who booked (A8); consistent with R6 through the composite FK. |
| R9 | ServiceType — Appointment | 1 : 0..N | Each appointment has exactly one service type; the duration comes from it (A3). |
| R10 | Dealership — Appointment | 1 : 0..N | An appointment takes place at one dealership; its bay and technician must belong to it. |
| R11 | ServiceBay — Appointment | 1 : 0..N | A bay has many appointments over time, but no two active ones overlap (A5). |
| R12 | Technician — Appointment | 1 : 0..N | Same as R11, for technicians (A5). |

Note: R7, R11 and R12 are ordinary one-to-many relationships on the diagram. "No
overlap" is a temporal rule that cardinality cannot express; it lives in Section 5.3.

---

## 5 Integrity constraints and indexes

### 5.1 Primary keys, unique keys, CHECKs

**Table 15.** Simple constraints.

| Table | Constraint | What it protects |
|---|---|---|
| all tables | PK | Each row is uniquely identified. |
| `dealership`, `skill`, `service_type` | `UNIQUE (code)` | Catalogue codes do not repeat. |
| `service_bay`, `technician` | `UNIQUE (dealership_id, code)` | Bay/employee codes do not repeat within a dealership. |
| `service_bay`, `technician` | `UNIQUE (id, dealership_id)` | Target for the composite FKs from `appointment`. |
| `vehicle` | `UNIQUE (vin)`, VIN format `CHECK` | One physical vehicle has one row (A8). |
| `vehicle` | `UNIQUE (id, customer_id)` | Target for the composite FK from `appointment`. |
| `dealership_opening_hours` | `CHECK day_of_week BETWEEN 1 AND 7`, `CHECK opens_at < closes_at`, `CHECK closes_at < '24:00'` | Valid weekday, window not reversed (A6), closing time representable as Java `LocalTime`. |
| `service_type` | `CHECK duration_minutes > 0 AND <= 1440` | Positive duration within one day. |
| `appointment` | `CHECK start_at < end_at` | Interval is neither empty nor reversed. |
| `appointment` | `CHECK status IN ('CONFIRMED','CANCELLED')` | Valid status (A10). |
| `appointment` | `UNIQUE (idempotency_key)` | One appointment per idempotency key, also under concurrent requests (D2). |
| `appointment` | `CHECK` key length 1..255; `CHECK (idempotency_key IS NULL) = (request_fingerprint IS NULL)` | A key is never stored without its fingerprint, or the reverse. |

### 5.2 Foreign keys, including composite ones

Plain foreign keys: every `*_id` column references its table. The default delete
behaviour is `NO ACTION` (a parent cannot be deleted while children exist), except for
pure dependent tables (`dealership_opening_hours`, `technician_skill`,
`service_type_required_skill`), which use `ON DELETE CASCADE` from their owner
(dealership, technician, service type). Appointments are never deleted by cascade.

The three composite foreign keys on `appointment` are the interesting part:

| Foreign key | References | In plain words |
|---|---|---|
| `(service_bay_id, dealership_id)` | `service_bay (id, dealership_id)` | The bay must belong to the appointment's dealership. |
| `(technician_id, dealership_id)` | `technician (id, dealership_id)` | The technician must belong to the appointment's dealership. |
| `(vehicle_id, customer_id)` | `vehicle (id, customer_id)` | The vehicle must belong to the appointment's customer. |

So a bug in the code (e.g. picking a bay from another dealership) is rejected by the
database instead of silently producing bad data.

### 5.3 The three exclusion constraints against double booking

```sql
CONSTRAINT appointment_no_bay_overlap
    EXCLUDE USING gist (service_bay_id WITH =, period WITH &&)
    WHERE (status <> 'CANCELLED'),
CONSTRAINT appointment_no_technician_overlap
    EXCLUDE USING gist (technician_id WITH =, period WITH &&)
    WHERE (status <> 'CANCELLED'),
CONSTRAINT appointment_no_vehicle_overlap
    EXCLUDE USING gist (vehicle_id WITH =, period WITH &&)
    WHERE (status <> 'CANCELLED')
```

In plain words: "no two non-cancelled appointments may have the **same bay** and
**overlapping time**", and the same for technicians and for vehicles. `period WITH &&`
uses half-open ranges, so 10:00–11:00 and 11:00–12:00 on the same bay are allowed. The
`WHERE status <> 'CANCELLED'` clause means a cancelled appointment frees its slot (used
once cancellation is added; A10). `CREATE EXTENSION btree_gist` is needed so a GiST index
can compare `uuid` with `=`.

**Why in the database.** Two parallel requests can both read "bay 1 is free" before
either writes. An exclusion constraint is checked at write time inside PostgreSQL: the
second insert waits for the first and then fails with `23P01` (or, when both wait for each
other, one fails with `40P01`), whatever the application does and however many instances
run. The constraints are the guard, not the way parallel
requests are sorted out: that is the job of a lock per dealership
(`system-design.md` Sections 6.3 and 6.4).

**What each violation means.** The constraints have explicit names, which appear in the
PostgreSQL error, so the application can tell them apart.

**Table 16.** Mapping of database conflicts.

| Violation | Meaning | Application reaction |
|---|---|---|
| `appointment_no_bay_overlap` (23P01) | Another request took this bay for an overlapping time. | `SlotTakenException`; try the next candidate pair (`system-design.md` Section 6.3). |
| `appointment_no_technician_overlap` (23P01) | Another request took this technician. | Same as above. |
| `appointment_no_vehicle_overlap` (23P01) | This vehicle already has an active appointment overlapping the slot; another pair cannot fix it. | `VehicleAlreadyBookedException`; no retry; HTTP 409 `vehicle-already-booked`. |
| `appointment_idempotency_key_uq` (23505) | A concurrent request with the same `Idempotency-Key` committed first. | `IdempotencyKeyConflictException`; look up the winner by key (`system-design.md` Section 6.5). |
| Deadlock (40P01) or serialization failure (40001); no constraint | Two concurrent inserts waited on each other in the constraint checks; PostgreSQL aborted this one. Only for writers that do not share the dealership lock. | Same as a bay conflict: `SlotTakenException`, next pair, counts toward the 3 attempts. |

The application also checks the vehicle inside the attempt, under the dealership lock;
the constraint covers what that lock does not, such as the same vehicle at two
dealerships at once.

### 5.4 Rules the database does **not** enforce

**Table 17.** Rules checked by the application.

| Rule | Why not in the database | Who checks |
|---|---|---|
| Technician holds the required skills (A4) | Needs a comparison of two sets of rows; CHECK/FK cannot do it, only a trigger (not used, D5). | The candidate query (Appendix A.1). |
| Inside opening hours (A6) | Needs a time-zone conversion and a lookup in another table. | `appointment` service, before searching candidates. |
| `end_at = start_at + duration_minutes` | Needs a lookup in `service_type`. | Computed once, in `appointment.domain`; the candidate query and the `INSERT` receive start and end as parameters. |
| Start in the future and at most a year ahead (`spec.md` BR-2, BR-12) | `now()` is not stable over time, so it cannot be used in a CHECK. | `appointment` service, using an injected `Clock` so it is testable. |
| Valid IANA time zone | The list depends on tzdata. | When a dealership is created or seeded. |
| Same idempotency key ⇒ same request | Needs the incoming request body, which the database never sees. | `appointment` service compares `request_fingerprint` (`system-design.md` Section 6.5). |

### 5.5 Indexes

**Table 18.** Indexes.

| Index | Source | Serves |
|---|---|---|
| B-tree on every PK and UNIQUE | Created by the constraint | Lookup by ID/code; target of foreign keys. |
| GiST `(service_bay_id, period)`, partial on `status <> 'CANCELLED'` | Created by the exclusion constraint | Overlap check on write; "which bays are busy in the slot" query. |
| GiST `(technician_id, period)`, partial likewise | Created by the exclusion constraint | Same, for technicians. |
| GiST `(vehicle_id, period)`, partial likewise | Created by the exclusion constraint | Same, for vehicles; also serves "appointments of a vehicle". |
| B-tree `(idempotency_key)` | Created by the UNIQUE constraint | Look-up of an earlier request by key. |
| `appointment (customer_id)` | Added | Appointments by customer; PostgreSQL does not index FK columns automatically. |
| `appointment (vehicle_id, customer_id)` | Added | FK checks when `vehicle` changes (the GiST index above is partial, so it cannot serve them). |
| `vehicle (customer_id)` | Added | Vehicles of a customer; FK checks when `customer` changes. |
| `technician_skill (skill_id)`, `service_type_required_skill (skill_id)` | Added | Reverse lookup "who has skill X"; the PK only serves the forward direction. |

No index is added for queries that are not in scope (e.g. listing appointments by day).

Only the vehicle foreign key gets an index for FK checks. An attempt to change a
vehicle's owner is a real operation (D8), and the check must find its appointments
quickly. The other foreign keys of `appointment` (`dealership_id`, `service_type_id`,
`(service_bay_id, dealership_id)`, `(technician_id, dealership_id)`) are only checked when
a dealership, service type, bay or technician is deleted or re-keyed. Nothing in scope
does that, so an index would slow every booking insert for no benefit. Add one together
with any feature that deletes or re-keys those rows.

---
---

## 6 DDL sketch

The DDL and seed below are copies of `V1__schema.sql` and `R__demo_seed.sql`, verified
on PostgreSQL 16 through Flyway on Testcontainers (`AppointmentSchemaIT`, `DemoSeedIT`).
If the two ever differ, the migration files win.

### 6.1 `src/main/resources/db/migration/V1__schema.sql`

```sql
-- Needed so a GiST index can combine uuid equality with range overlap.
CREATE EXTENSION IF NOT EXISTS btree_gist;

-- ===== catalog =====

CREATE TABLE dealership (
    id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code      text NOT NULL,
    name      text NOT NULL,
    time_zone text NOT NULL,
    CONSTRAINT dealership_code_uq UNIQUE (code)
);

CREATE TABLE dealership_opening_hours (
    dealership_id uuid     NOT NULL REFERENCES dealership (id) ON DELETE CASCADE,
    day_of_week   smallint NOT NULL,
    opens_at      time     NOT NULL,
    closes_at     time     NOT NULL,
    CONSTRAINT dealership_opening_hours_pk PRIMARY KEY (dealership_id, day_of_week),
    CONSTRAINT dealership_opening_hours_day_ck CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT dealership_opening_hours_order_ck CHECK (opens_at < closes_at),
    -- time accepts '24:00', which java.time.LocalTime cannot represent
    CONSTRAINT dealership_opening_hours_close_ck CHECK (closes_at < '24:00')
);

CREATE TABLE skill (
    id   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code text NOT NULL,
    name text NOT NULL,
    CONSTRAINT skill_code_uq UNIQUE (code)
);

CREATE TABLE service_type (
    id               uuid    PRIMARY KEY DEFAULT gen_random_uuid(),
    code             text    NOT NULL,
    name             text    NOT NULL,
    duration_minutes integer NOT NULL,
    CONSTRAINT service_type_code_uq UNIQUE (code),
    CONSTRAINT service_type_duration_ck CHECK (duration_minutes > 0 AND duration_minutes <= 1440)
);

CREATE TABLE service_type_required_skill (
    service_type_id uuid NOT NULL REFERENCES service_type (id) ON DELETE CASCADE,
    skill_id        uuid NOT NULL REFERENCES skill (id),
    CONSTRAINT service_type_required_skill_pk PRIMARY KEY (service_type_id, skill_id)
);
CREATE INDEX service_type_required_skill_skill_idx ON service_type_required_skill (skill_id);

-- ===== resource =====

CREATE TABLE service_bay (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    dealership_id uuid NOT NULL REFERENCES dealership (id),
    code          text NOT NULL,
    name          text NOT NULL,
    CONSTRAINT service_bay_code_uq UNIQUE (dealership_id, code),
    -- Target of the composite FK that keeps a booking's bay in the booking's dealership.
    CONSTRAINT service_bay_id_dealership_uq UNIQUE (id, dealership_id)
);

CREATE TABLE technician (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    dealership_id uuid NOT NULL REFERENCES dealership (id),
    code          text NOT NULL,
    full_name     text NOT NULL,
    CONSTRAINT technician_code_uq UNIQUE (dealership_id, code),
    CONSTRAINT technician_id_dealership_uq UNIQUE (id, dealership_id)
);

CREATE TABLE technician_skill (
    technician_id uuid NOT NULL REFERENCES technician (id) ON DELETE CASCADE,
    skill_id      uuid NOT NULL REFERENCES skill (id),
    CONSTRAINT technician_skill_pk PRIMARY KEY (technician_id, skill_id)
);
CREATE INDEX technician_skill_skill_idx ON technician_skill (skill_id);

-- ===== customer =====

CREATE TABLE customer (
    id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    full_name text NOT NULL,
    email     text,
    phone     text
);

CREATE TABLE vehicle (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id uuid NOT NULL REFERENCES customer (id),
    vin         text NOT NULL,
    make        text NOT NULL,
    model       text NOT NULL,
    model_year  smallint,
    CONSTRAINT vehicle_vin_uq UNIQUE (vin),
    CONSTRAINT vehicle_vin_format_ck CHECK (vin ~ '^[A-HJ-NPR-Z0-9]{17}$'),
    CONSTRAINT vehicle_model_year_ck CHECK (model_year BETWEEN 1900 AND 2100),
    CONSTRAINT vehicle_id_customer_uq UNIQUE (id, customer_id)
);
CREATE INDEX vehicle_customer_idx ON vehicle (customer_id);

-- ===== appointment =====

CREATE TABLE appointment (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    dealership_id   uuid        NOT NULL REFERENCES dealership (id),
    customer_id     uuid        NOT NULL,
    vehicle_id      uuid        NOT NULL,
    service_type_id uuid        NOT NULL REFERENCES service_type (id),
    service_bay_id  uuid        NOT NULL,
    technician_id   uuid        NOT NULL,
    start_at        timestamptz NOT NULL,
    end_at          timestamptz NOT NULL,
    period          tstzrange   GENERATED ALWAYS AS (tstzrange(start_at, end_at, '[)')) STORED,
    status          text        NOT NULL DEFAULT 'CONFIRMED',
    idempotency_key     text,
    request_fingerprint text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT appointment_time_order_ck CHECK (start_at < end_at),
    CONSTRAINT appointment_status_ck CHECK (status IN ('CONFIRMED', 'CANCELLED')),
    CONSTRAINT appointment_idempotency_key_uq UNIQUE (idempotency_key),
    CONSTRAINT appointment_idempotency_key_length_ck
        CHECK (length(idempotency_key) BETWEEN 1 AND 255),
    CONSTRAINT appointment_idempotency_pair_ck
        CHECK ((idempotency_key IS NULL) = (request_fingerprint IS NULL)),
    CONSTRAINT appointment_vehicle_customer_fk
        FOREIGN KEY (vehicle_id, customer_id) REFERENCES vehicle (id, customer_id),
    CONSTRAINT appointment_bay_dealership_fk
        FOREIGN KEY (service_bay_id, dealership_id) REFERENCES service_bay (id, dealership_id),
    CONSTRAINT appointment_technician_dealership_fk
        FOREIGN KEY (technician_id, dealership_id) REFERENCES technician (id, dealership_id),
    -- The database, not the application, is the final guard against double booking.
    CONSTRAINT appointment_no_bay_overlap
        EXCLUDE USING gist (service_bay_id WITH =, period WITH &&)
        WHERE (status <> 'CANCELLED'),
    CONSTRAINT appointment_no_technician_overlap
        EXCLUDE USING gist (technician_id WITH =, period WITH &&)
        WHERE (status <> 'CANCELLED'),
    CONSTRAINT appointment_no_vehicle_overlap
        EXCLUDE USING gist (vehicle_id WITH =, period WITH &&)
        WHERE (status <> 'CANCELLED')
);
CREATE INDEX appointment_customer_idx ON appointment (customer_id);
CREATE INDEX appointment_vehicle_idx ON appointment (vehicle_id, customer_id);
```

### 6.2 `src/main/resources/db/seed/R__demo_seed.sql` (`demo` profile only)

Seed data lives in its own folder, `db/seed`. Only the `demo` profile adds that folder to
Flyway:

```yaml
# application-demo.yml
spring:
  flyway:
    locations: classpath:db/migration,classpath:db/seed
```

Tests use only `db/migration` (schema only) and create the data they need. The seed is a
*repeatable* migration (`R__`): Flyway re-runs it when its content changes, so every
statement uses fixed IDs and `ON CONFLICT DO NOTHING`. IDs carry a per-table prefix so
they are easy to recognise in a demo (`1…` dealership, `2…` skill, `3…` service type,
`4…` bay, `5…` technician, `6…` customer, `7…` vehicle, `8…` appointment). All names and
VINs are made up.

**Limits of `R__` + `ON CONFLICT DO NOTHING` (by design, for a demo only).**

- **Edits are not applied.** If a seed row is changed in the file (e.g. a new technician
  name), Flyway re-runs the script, but the `INSERT` hits the existing ID and does
  nothing: the database keeps the old values.
- **Deletions are not applied.** Removing a row from the file does not remove it from the
  database.
- **The demo appointment's date is fixed at first run** (next bullet).

The supported way to pick up any seed change is to recreate the demo database
(`docker compose down -v`, then `docker compose up`). `ON CONFLICT DO UPDATE` was not
chosen: it would apply edits but still not deletions, and it would make the seed harder
to read for little gain.

**Keeping the demo in the future.** A hard-coded date would fall into the past and the
booking API rejects past start times (`spec.md` BR-2). The seed therefore computes the demo date
when it runs: **Monday of next week, 09:00 London time** (always 1 to 7 days ahead).
Because the script text does not change, Flyway runs it only once per database, so in a
long-lived database the date eventually passes; recreating the demo database (as above)
moves it forward again. The README's demo steps start with that command. Appendix A.3
uses the same expression, so it always targets the seeded slot.

```sql
INSERT INTO dealership (id, code, name, time_zone) VALUES
    ('10000000-0000-0000-0000-000000000001', 'LDN-01', 'Demo Motors London', 'Europe/London')
ON CONFLICT DO NOTHING;

-- Mon-Fri 08:00-18:00, Sat 09:00-13:00, Sun closed (no row).
INSERT INTO dealership_opening_hours (dealership_id, day_of_week, opens_at, closes_at) VALUES
    ('10000000-0000-0000-0000-000000000001', 1, '08:00', '18:00'),
    ('10000000-0000-0000-0000-000000000001', 2, '08:00', '18:00'),
    ('10000000-0000-0000-0000-000000000001', 3, '08:00', '18:00'),
    ('10000000-0000-0000-0000-000000000001', 4, '08:00', '18:00'),
    ('10000000-0000-0000-0000-000000000001', 5, '08:00', '18:00'),
    ('10000000-0000-0000-0000-000000000001', 6, '09:00', '13:00')
ON CONFLICT DO NOTHING;

INSERT INTO skill (id, code, name) VALUES
    ('20000000-0000-0000-0000-000000000001', 'GENERAL',     'General servicing'),
    ('20000000-0000-0000-0000-000000000002', 'BRAKES',      'Brake systems'),
    ('20000000-0000-0000-0000-000000000003', 'EV_HV',       'EV high-voltage systems'),
    ('20000000-0000-0000-0000-000000000004', 'DIAGNOSTICS', 'Electronic diagnostics')
ON CONFLICT DO NOTHING;

INSERT INTO service_type (id, code, name, duration_minutes) VALUES
    ('30000000-0000-0000-0000-000000000001', 'OIL_CHANGE',       'Oil and filter change', 60),
    ('30000000-0000-0000-0000-000000000002', 'BRAKE_PADS',       'Brake pad replacement', 90),
    ('30000000-0000-0000-0000-000000000003', 'EV_BATTERY_CHECK', 'EV battery health check', 120)
ON CONFLICT DO NOTHING;

INSERT INTO service_type_required_skill (service_type_id, skill_id) VALUES
    ('30000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001'),
    ('30000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000002'),
    ('30000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000003'),
    ('30000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000004')
ON CONFLICT DO NOTHING;

INSERT INTO service_bay (id, dealership_id, code, name) VALUES
    ('40000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', 'BAY-1', 'Bay 1'),
    ('40000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001', 'BAY-2', 'Bay 2')
ON CONFLICT DO NOTHING;

INSERT INTO technician (id, dealership_id, code, full_name) VALUES
    ('50000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', 'T-01', 'Alex Carter'),
    ('50000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001', 'T-02', 'Sam Patel'),
    ('50000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000001', 'T-03', 'Jo Nguyen')
ON CONFLICT DO NOTHING;

-- T-01: general + brakes. T-02: general only. T-03: general + EV + diagnostics.
INSERT INTO technician_skill (technician_id, skill_id) VALUES
    ('50000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001'),
    ('50000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000002'),
    ('50000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001'),
    ('50000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001'),
    ('50000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000003'),
    ('50000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000004')
ON CONFLICT DO NOTHING;

INSERT INTO customer (id, full_name, email, phone) VALUES
    ('60000000-0000-0000-0000-000000000001', 'Taylor Brooks', 'taylor@example.com', '+44 20 7946 0001'),
    ('60000000-0000-0000-0000-000000000002', 'Morgan Lee',    'morgan@example.com', '+44 20 7946 0002')
ON CONFLICT DO NOTHING;

INSERT INTO vehicle (id, customer_id, vin, make, model, model_year) VALUES
    ('70000000-0000-0000-0000-000000000001', '60000000-0000-0000-0000-000000000001', 'WVWZZZ1KZ6W000001', 'Volkswagen', 'Golf',  2019),
    ('70000000-0000-0000-0000-000000000002', '60000000-0000-0000-0000-000000000001', 'SAJAA01A0BL000002', 'Jaguar',     'XF',    2021),
    ('70000000-0000-0000-0000-000000000003', '60000000-0000-0000-0000-000000000002', 'JTDKB20U000000003', 'Toyota',     'Prius', 2020)
ON CONFLICT DO NOTHING;

-- One existing booking so the demo can show conflicts: BAY-1, T-01 and the Golf,
-- 09:00-10:30 London time on Monday of next week, computed when this script first runs.
INSERT INTO appointment (id, dealership_id, customer_id, vehicle_id, service_type_id,
                         service_bay_id, technician_id, start_at, end_at)
SELECT '80000000-0000-0000-0000-000000000001'::uuid,
       '10000000-0000-0000-0000-000000000001'::uuid,
       '60000000-0000-0000-0000-000000000001'::uuid,
       '70000000-0000-0000-0000-000000000001'::uuid,
       '30000000-0000-0000-0000-000000000002'::uuid,
       '40000000-0000-0000-0000-000000000001'::uuid,
       '50000000-0000-0000-0000-000000000001'::uuid,
       demo.start_at,
       demo.start_at + interval '90 minutes'
FROM (SELECT (date_trunc('week', now() AT TIME ZONE 'Europe/London')
              + interval '7 days 9 hours') AT TIME ZONE 'Europe/London' AS start_at) AS demo
ON CONFLICT DO NOTHING;
```

`date_trunc('week', …)` returns the Monday of the current week in London local time;
adding 7 days and 9 hours gives next Monday 09:00 local; `AT TIME ZONE` turns that local
time back into an absolute `timestamptz`, so the result is right in both winter (GMT) and
summer (BST).

With this seed, at 09:30 on the demo Monday (London time):

- `BRAKE_PADS` for the Prius → **409 `slot-unavailable`**: only T-01 has `BRAKES` and T-01
  is busy, even though BAY-2 is free;
- `OIL_CHANGE` for the Prius → **201**, with BAY-2 and T-02;
- any service for the Golf → **409 `vehicle-already-booked`**: the Golf is already booked
  until 10:30.

Together these show that the bay, the person and the vehicle are all checked.

---

## Appendix A Example queries

### A.1 Find free (bay, technician) pairs for a slot

Parameters: `:dealership_id`, `:service_type_id`, `:start_at`, `:end_at`, `:limit`. The
end is computed once, in `appointment.domain` (`start + duration`), and passed in; the
query does not recompute it, and the `INSERT` uses the same values.

```sql
WITH slot AS (
    SELECT tstzrange(CAST(:start_at AS timestamptz),
                     CAST(:end_at   AS timestamptz),
                     '[)') AS period
),
free_bay AS (
    SELECT b.id, b.code
    FROM service_bay b, slot s
    WHERE b.dealership_id = :dealership_id
      AND NOT EXISTS (
          SELECT 1 FROM appointment a
          WHERE a.service_bay_id = b.id
            AND a.status <> 'CANCELLED'
            AND a.period && s.period)
),
free_qualified_technician AS (
    SELECT t.id, t.code
    FROM technician t, slot s
    WHERE t.dealership_id = :dealership_id
      -- qualified: no required skill is missing (A4)
      AND NOT EXISTS (
          SELECT 1 FROM service_type_required_skill r
          WHERE r.service_type_id = :service_type_id
            AND NOT EXISTS (
                SELECT 1 FROM technician_skill ts
                WHERE ts.technician_id = t.id
                  AND ts.skill_id = r.skill_id))
      AND NOT EXISTS (
          SELECT 1 FROM appointment a
          WHERE a.technician_id = t.id
            AND a.status <> 'CANCELLED'
            AND a.period && s.period)
)
SELECT b.id AS service_bay_id, t.id AS technician_id
FROM free_bay b
CROSS JOIN free_qualified_technician t
ORDER BY b.code, t.code
LIMIT :limit;
```

The predicate `a.status <> 'CANCELLED' AND a.period && …` matches the exclusion
constraints' predicate, so the planner can use the GiST indexes those constraints
created. "No required skill is missing" is written as two nested `NOT EXISTS`
(relational division): if the service type requires no skills, the condition is always
true, matching A4.

### A.2 One booking attempt and the retry loop

Each attempt is its own transaction (`system-design.md` Section 6.3). At the SQL level:

```sql
-- Attempt n: its own transaction, READ COMMITTED (the default)
BEGIN;
-- wait for other attempts at this dealership; released by COMMIT or ROLLBACK.
-- A statement of its own, so that the queries below see what those attempts committed.
SELECT pg_advisory_xact_lock(hashtextextended(:dealership_id, 0));
-- stop with 409 vehicle-already-booked if the vehicle has an overlapping appointment
-- run A.1 and take the first row as (:service_bay_id, :technician_id)
INSERT INTO appointment (dealership_id, customer_id, vehicle_id, service_type_id,
                         service_bay_id, technician_id, start_at, end_at,
                         idempotency_key, request_fingerprint)
VALUES (:dealership_id, :customer_id, :vehicle_id, :service_type_id,
        :service_bay_id, :technician_id, :start_at, :end_at,
        :idempotency_key, :request_fingerprint)
RETURNING id;
COMMIT;
-- On 23P01, 23505, 40P01 or 40001 the transaction is aborted: ROLLBACK.
-- The service then applies system-design.md Section 6.5 (if a key was sent) and Table 16:
-- bay/technician conflict -> attempt n+1 in a NEW transaction (max 3 attempts).
```

In the application (sketch; idempotency handling of `system-design.md` Section 6.5 omitted):

```java
// BookAppointmentService: deliberately NOT @Transactional.
for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
    try {
        // BookingAttempt is a separate bean, so its @Transactional proxy applies.
        // Inside: dealership lock, vehicle check, candidate query, saveAndFlush, violation -> thrown domain exception.
        return bookingAttempt.tryBook(command);
    } catch (SlotTakenException e) {
        log.info("booking.slot_taken reason={} attempt={}", e.reason(), attempt);
    }
}
throw SlotUnavailableException.afterLostRaces(slot); // HTTP 409 slot-unavailable
```

`VehicleAlreadyBookedException` and `SlotUnavailableException` when no pair is free are not
caught by the loop; they become HTTP 409 responses. For a request with an
`Idempotency-Key`, every 409 first goes through one more look-up by key
(`system-design.md` Section 6.5).

### A.3 Trying the guards by hand (with the seed in 6.2)

Run in autocommit mode (each statement on its own), because a failed statement aborts an
open transaction. Times are taken from the seeded appointment, so these statements work
whenever the seed ran.

```sql
-- Fails with 23P01 (appointment_no_bay_overlap): BAY-1 is busy until 10:30.
INSERT INTO appointment (dealership_id, customer_id, vehicle_id, service_type_id,
                         service_bay_id, technician_id, start_at, end_at)
SELECT seed.dealership_id,
       '60000000-0000-0000-0000-000000000002'::uuid,
       '70000000-0000-0000-0000-000000000003'::uuid,
       '30000000-0000-0000-0000-000000000001'::uuid,
       seed.service_bay_id,
       '50000000-0000-0000-0000-000000000002'::uuid,
       seed.start_at + interval '60 minutes',
       seed.start_at + interval '120 minutes'
FROM appointment seed
WHERE seed.id = '80000000-0000-0000-0000-000000000001';

-- Fails with 23P01 (appointment_no_vehicle_overlap): the Golf is already booked,
-- even with another bay and another technician.
INSERT INTO appointment (dealership_id, customer_id, vehicle_id, service_type_id,
                         service_bay_id, technician_id, start_at, end_at)
SELECT seed.dealership_id, seed.customer_id, seed.vehicle_id,
       '30000000-0000-0000-0000-000000000001'::uuid,
       '40000000-0000-0000-0000-000000000002'::uuid,
       '50000000-0000-0000-0000-000000000002'::uuid,
       seed.start_at + interval '30 minutes',
       seed.start_at + interval '90 minutes'
FROM appointment seed
WHERE seed.id = '80000000-0000-0000-0000-000000000001';

-- Succeeds: starts exactly when the seeded booking ends (half-open interval).
INSERT INTO appointment (dealership_id, customer_id, vehicle_id, service_type_id,
                         service_bay_id, technician_id, start_at, end_at)
SELECT seed.dealership_id,
       '60000000-0000-0000-0000-000000000002'::uuid,
       '70000000-0000-0000-0000-000000000003'::uuid,
       '30000000-0000-0000-0000-000000000001'::uuid,
       seed.service_bay_id,
       '50000000-0000-0000-0000-000000000002'::uuid,
       seed.end_at,
       seed.end_at + interval '60 minutes'
FROM appointment seed
WHERE seed.id = '80000000-0000-0000-0000-000000000001';

-- Clean up the row created above (the Prius has no seeded appointment).
DELETE FROM appointment WHERE vehicle_id = '70000000-0000-0000-0000-000000000003';
```

---

*End of document KSS-ERD-001 Rev. B.*
