package com.example.scheduler.appointment.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.example.scheduler.appointment.domain.AppointmentStore;
import com.example.scheduler.appointment.domain.BayId;
import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.CustomerId;
import com.example.scheduler.appointment.domain.DealershipId;
import com.example.scheduler.appointment.domain.IdempotencyKeyConflictException;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.ResourcePair;
import com.example.scheduler.appointment.domain.ServiceTypeId;
import com.example.scheduler.appointment.domain.SlotTakenException;
import com.example.scheduler.appointment.domain.TechnicianId;
import com.example.scheduler.appointment.domain.VehicleAlreadyBookedException;
import com.example.scheduler.appointment.domain.VehicleId;
import com.example.scheduler.support.BookingFixture;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Each constraint that can reject an appointment insert maps to the domain exception of
 * system-design.md Section 6.3, on real PostgreSQL.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class DatabaseConflictsIT {

  private static final Instant TEN = Instant.parse("2030-01-07T10:00:00Z");

  @Autowired JdbcTemplate jdbc;
  @Autowired AppointmentStore appointments;

  private BookingFixture fixture;
  private BayId firstBay;
  private BayId secondBay;
  private TechnicianId firstTechnician;
  private TechnicianId secondTechnician;
  private VehicleId otherVehicle;

  @BeforeEach
  void setUp() {
    fixture = BookingFixture.create(jdbc);
    firstBay = new BayId(fixture.bayId);
    secondBay = new BayId(fixture.addBay("BAY-2"));
    firstTechnician = new TechnicianId(fixture.technicianId);
    secondTechnician = new TechnicianId(fixture.addTechnician("T-02"));
    otherVehicle = new VehicleId(fixture.addVehicle());
    // The appointment every insert below collides with: the fixture's vehicle on BAY-1 and T-01.
    appointments.insert(
        booking(new VehicleId(fixture.vehicleId)), new ResourcePair(firstBay, firstTechnician));
  }

  @AfterEach
  void tearDown() {
    fixture.delete();
  }

  @Test
  @DisplayName(
      "Bay and technician overlaps are lost races, a vehicle overlap is vehicle-already-booked,"
          + " a repeated key is a key conflict; the database error stays the cause")
  void mapsEachConstraintViolationToItsDomainException() {
    SlotTakenException bayTaken =
        catchThrowableOfType(
            SlotTakenException.class,
            () ->
                appointments.insert(
                    booking(otherVehicle), new ResourcePair(firstBay, secondTechnician)));
    assertThat(bayTaken.reason()).isEqualTo("appointment_no_bay_overlap");
    assertThat(bayTaken).hasCauseInstanceOf(DataIntegrityViolationException.class);

    SlotTakenException technicianTaken =
        catchThrowableOfType(
            SlotTakenException.class,
            () ->
                appointments.insert(
                    booking(otherVehicle), new ResourcePair(secondBay, firstTechnician)));
    assertThat(technicianTaken.reason()).isEqualTo("appointment_no_technician_overlap");

    assertThatThrownBy(() ->
            appointments.insert(
                booking(new VehicleId(fixture.vehicleId)),
                new ResourcePair(secondBay, secondTechnician)))
        .isInstanceOf(VehicleAlreadyBookedException.class)
        .hasCauseInstanceOf(DataIntegrityViolationException.class);

    // TODO: insert through the store once it writes the key (S6); until then plain SQL.
    insertWithKey("key-1", firstBay, "2030-01-08T10:00:00Z");
    DataIntegrityViolationException repeatedKey =
        catchThrowableOfType(
            DataIntegrityViolationException.class,
            () -> insertWithKey("key-1", secondBay, "2030-01-09T10:00:00Z"));
    assertThat(
            DatabaseConflicts.toDomainException(
                repeatedKey, booking(otherVehicle), new ResourcePair(secondBay, secondTechnician)))
        .isInstanceOf(IdempotencyKeyConflictException.class)
        .hasCause(repeatedKey);
    assertThat(fixture.appointmentCount()).isEqualTo(2);
  }

  private PlannedBooking booking(VehicleId vehicleId) {
    return PlannedBooking.of(
        new BookingRequest(
            new CustomerId(fixture.customerId),
            vehicleId,
            new ServiceTypeId(fixture.serviceTypeId),
            new DealershipId(fixture.dealershipId),
            TEN),
        Duration.ofMinutes(60));
  }

  @ParameterizedTest(name = "SQLState {0}")
  @ValueSource(strings = {"40P01", "40001"})
  @DisplayName(
      "BR-9: a deadlock or serialization failure raised by PostgreSQL reaches the store as a lost"
          + " race, through Hibernate's and Spring's exception translation")
  void translatesAbortRaisedByPostgresAsLostRace(String sqlState) {
    // A real deadlock needs two transactions locking in opposite order; a trigger that raises
    // the same SQLState for one vehicle takes exactly the same path through the driver.
    jdbc.execute(
        """
        CREATE FUNCTION test_abort_insert() RETURNS trigger AS $$
        BEGIN
          RAISE EXCEPTION 'aborted by test' USING ERRCODE = '%s';
        END $$ LANGUAGE plpgsql
        """
            .formatted(sqlState));
    jdbc.execute(
        "CREATE TRIGGER test_abort_insert BEFORE INSERT ON appointment FOR EACH ROW"
            + " WHEN (NEW.vehicle_id = '%s') EXECUTE FUNCTION test_abort_insert()"
                .formatted(otherVehicle.value()));
    try {
      SlotTakenException lostRace =
          catchThrowableOfType(
              SlotTakenException.class,
              () ->
                  appointments.insert(
                      booking(otherVehicle), new ResourcePair(secondBay, secondTechnician)));
      assertThat(lostRace.reason()).isEqualTo(sqlState);
    } finally {
      jdbc.execute("DROP TRIGGER test_abort_insert ON appointment");
      jdbc.execute("DROP FUNCTION test_abort_insert()");
    }
  }

  private void insertWithKey(String key, BayId bay, String startAt) {
    jdbc.update(
        "INSERT INTO appointment (dealership_id, customer_id, vehicle_id, service_type_id,"
            + " service_bay_id, technician_id, start_at, end_at, idempotency_key,"
            + " request_fingerprint)"
            + " VALUES (?, ?, ?, ?, ?, ?, CAST(? AS timestamptz),"
            + " CAST(? AS timestamptz) + interval '1 hour', ?, 'fingerprint')",
        fixture.dealershipId,
        fixture.customerId,
        otherVehicle.value(),
        fixture.serviceTypeId,
        bay.value(),
        secondTechnician.value(),
        startAt,
        startAt,
        key);
  }
}
