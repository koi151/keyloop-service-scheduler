package com.example.scheduler.appointment.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database guards of NFR-1 and NFR-4, checked with plain SQL against the Flyway schema. Each
 * test runs in a transaction that is rolled back, so it leaves no rows behind.
 */
// RANDOM_PORT only to share the HTTP tests' Spring context, and so their database container.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
@Transactional
class AppointmentSchemaIT {

  private static final OffsetDateTime TEN =
      OffsetDateTime.of(2030, 1, 7, 10, 0, 0, 0, ZoneOffset.UTC);
  private static final OffsetDateTime ELEVEN = TEN.plusHours(1);
  private static final OffsetDateTime TWELVE = TEN.plusHours(2);

  @Autowired JdbcTemplate jdbc;

  private UUID dealership;
  private UUID serviceType;
  private final UUID[] bays = new UUID[2];
  private final UUID[] technicians = new UUID[2];
  private final UUID[] customers = new UUID[2];
  private final UUID[] vehicles = new UUID[2];

  /** Which resource two appointments share; they differ in the other two. */
  enum SharedResource {
    BAY("appointment_no_bay_overlap"),
    TECHNICIAN("appointment_no_technician_overlap"),
    VEHICLE("appointment_no_vehicle_overlap");

    final String constraint;

    SharedResource(String constraint) {
      this.constraint = constraint;
    }
  }

  @BeforeEach
  void createResources() {
    dealership = insertDealership();
    serviceType = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO service_type (id, code, name, duration_minutes) VALUES (?, ?, 'Test', 60)",
        serviceType,
        "ST-" + serviceType);
    for (int i = 0; i < 2; i++) {
      bays[i] = insertBay(dealership, "BAY-" + i);
      technicians[i] = UUID.randomUUID();
      jdbc.update(
          "INSERT INTO technician (id, dealership_id, code, full_name) VALUES (?, ?, ?, 'Tech')",
          technicians[i],
          dealership,
          "T-" + i);
      customers[i] = UUID.randomUUID();
      jdbc.update("INSERT INTO customer (id, full_name) VALUES (?, 'Customer')", customers[i]);
      vehicles[i] = UUID.randomUUID();
      jdbc.update(
          "INSERT INTO vehicle (id, customer_id, vin, make, model) VALUES (?, ?, ?, 'Make', 'Model')",
          vehicles[i],
          customers[i],
          randomVin());
    }
  }

  @ParameterizedTest
  @EnumSource(SharedResource.class)
  @DisplayName(
      "NFR-1: an overlapping appointment on the same bay, technician or vehicle is rejected")
  void rejectsOverlapOnSharedResource(SharedResource shared) {
    insertAppointment(bays[0], technicians[0], 0, TEN, TWELVE, "CONFIRMED");

    int bay = shared == SharedResource.BAY ? 0 : 1;
    int technician = shared == SharedResource.TECHNICIAN ? 0 : 1;
    int vehicle = shared == SharedResource.VEHICLE ? 0 : 1;
    SQLException error =
        sqlError(() ->
            insertAppointment(
                bays[bay],
                technicians[technician],
                vehicle,
                ELEVEN,
                ELEVEN.plusHours(2),
                "CONFIRMED"));

    assertThat(error.getSQLState()).isEqualTo("23P01");
    assertThat(error.getMessage()).contains(shared.constraint);
  }

  @Test
  @DisplayName(
      "BR-1: [10:00,11:00) and [11:00,12:00) on the same bay, technician and vehicle touch")
  void acceptsTouchingIntervalsOnSameResources() {
    insertAppointment(bays[0], technicians[0], 0, TEN, ELEVEN, "CONFIRMED");

    assertThatCode(() -> insertAppointment(bays[0], technicians[0], 0, ELEVEN, TWELVE, "CONFIRMED"))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("A10: a cancelled appointment does not block its bay, technician or vehicle")
  void cancelledAppointmentDoesNotBlock() {
    insertAppointment(bays[0], technicians[0], 0, TEN, TWELVE, "CANCELLED");

    assertThatCode(() -> insertAppointment(bays[0], technicians[0], 0, TEN, TWELVE, "CONFIRMED"))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("NFR-4: a bay of another dealership is rejected by the composite foreign key")
  void rejectsBayOfAnotherDealership() {
    UUID otherBay = insertBay(insertDealership(), "BAY-X");

    SQLException error =
        sqlError(() -> insertAppointment(otherBay, technicians[0], 0, TEN, ELEVEN, "CONFIRMED"));

    assertThat(error.getSQLState()).isEqualTo("23503");
    assertThat(error.getMessage()).contains("appointment_bay_dealership_fk");
  }

  @Test
  @DisplayName("NFR-4: a technician of another dealership is rejected by the composite foreign key")
  void rejectsTechnicianOfAnotherDealership() {
    UUID otherDealership = insertDealership();
    UUID otherTechnician = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO technician (id, dealership_id, code, full_name) VALUES (?, ?, 'T-X', 'Tech')",
        otherTechnician,
        otherDealership);

    SQLException error =
        sqlError(() -> insertAppointment(bays[0], otherTechnician, 0, TEN, ELEVEN, "CONFIRMED"));

    assertThat(error.getSQLState()).isEqualTo("23503");
    assertThat(error.getMessage()).contains("appointment_technician_dealership_fk");
  }

  @Test
  @DisplayName("NFR-4: a vehicle of another customer is rejected by the composite foreign key")
  void rejectsVehicleOfAnotherCustomer() {
    SQLException error =
        sqlError(() ->
            jdbc.update(
                "INSERT INTO appointment (dealership_id, customer_id, vehicle_id, service_type_id,"
                    + " service_bay_id, technician_id, start_at, end_at)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                dealership,
                customers[0],
                vehicles[1],
                serviceType,
                bays[0],
                technicians[0],
                TEN,
                ELEVEN));

    assertThat(error.getSQLState()).isEqualTo("23503");
    assertThat(error.getMessage()).contains("appointment_vehicle_customer_fk");
  }

  @Test
  @DisplayName("a closing time of 24:00 is rejected, because LocalTime cannot hold it")
  void rejectsClosingTimeOfMidnight() {
    SQLException error =
        sqlError(() ->
            jdbc.update(
                "INSERT INTO dealership_opening_hours (dealership_id, day_of_week, opens_at, closes_at)"
                    + " VALUES (?, 1, '08:00', '24:00')",
                dealership));

    assertThat(error.getSQLState()).isEqualTo("23514");
    assertThat(error.getMessage()).contains("dealership_opening_hours_close_ck");
  }

  private void insertAppointment(
      UUID bay,
      UUID technician,
      int party,
      OffsetDateTime start,
      OffsetDateTime end,
      String status) {
    jdbc.update(
        "INSERT INTO appointment (dealership_id, customer_id, vehicle_id, service_type_id,"
            + " service_bay_id, technician_id, start_at, end_at, status)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
        dealership,
        customers[party],
        vehicles[party],
        serviceType,
        bay,
        technician,
        start,
        end,
        status);
  }

  private UUID insertDealership() {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO dealership (id, code, name, time_zone) VALUES (?, ?, 'Test', 'Europe/London')",
        id,
        "D-" + id);
    return id;
  }

  private UUID insertBay(UUID dealershipId, String code) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO service_bay (id, dealership_id, code, name) VALUES (?, ?, ?, 'Bay')",
        id,
        dealershipId,
        code);
    return id;
  }

  private static String randomVin() {
    return UUID.randomUUID().toString().replace("-", "").substring(0, 17).toUpperCase(Locale.ROOT);
  }

  /** The driver's error under Spring's translated exception, so SQLState can be asserted. */
  private static SQLException sqlError(Runnable statement) {
    Throwable thrown = catchThrowable(statement::run);
    for (Throwable t = thrown; t != null; t = t.getCause()) {
      if (t instanceof SQLException sql) {
        return sql;
      }
    }
    throw new AssertionError("expected an SQLException, got " + thrown, thrown);
  }
}
