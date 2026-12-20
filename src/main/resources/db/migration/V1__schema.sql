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
