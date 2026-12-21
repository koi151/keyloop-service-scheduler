package com.example.scheduler.appointment.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.appointment.domain.BayId;
import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.CustomerId;
import com.example.scheduler.appointment.domain.DealershipId;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.ResourcePair;
import com.example.scheduler.appointment.domain.ServiceTypeId;
import com.example.scheduler.appointment.domain.SlotTakenException;
import com.example.scheduler.appointment.domain.TechnicianId;
import com.example.scheduler.appointment.domain.VehicleId;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * The translation alone, on failures built by hand with the SQLState the driver reports; {@link
 * DatabaseConflictsIT} sends real ones from PostgreSQL through the store.
 */
class DatabaseConflictsTest {

  private static final PlannedBooking BOOKING =
      PlannedBooking.of(
          new BookingRequest(
              new CustomerId(UUID.randomUUID()),
              new VehicleId(UUID.randomUUID()),
              new ServiceTypeId(UUID.randomUUID()),
              new DealershipId(UUID.randomUUID()),
              Instant.parse("2030-01-07T10:00:00Z")),
          Duration.ofMinutes(60));
  private static final ResourcePair PAIR =
      new ResourcePair(new BayId(UUID.randomUUID()), new TechnicianId(UUID.randomUUID()));

  @ParameterizedTest(name = "SQLState {0}")
  @ValueSource(strings = {"40P01", "40001"})
  @DisplayName("BR-9: a deadlock or serialization failure is a lost race, retried like an overlap")
  void treatsDeadlockAsLostRace(String sqlState) {
    DataAccessException failure =
        new CannotAcquireLockException("insert failed", new SQLException("aborted", sqlState));

    RuntimeException translated = DatabaseConflicts.toDomainException(failure, BOOKING, PAIR);

    assertThat(translated).isInstanceOf(SlotTakenException.class).hasCause(failure);
    assertThat(((SlotTakenException) translated).reason()).isEqualTo("deadlock");
  }

  @Test
  @DisplayName("A violation that is no booking conflict is passed on unchanged, never retried")
  void passesOnOtherViolationsUnchanged() {
    DataAccessException failure =
        new DataIntegrityViolationException(
            "insert failed",
            new SQLException(
                "insert or update on table \"appointment\" violates foreign key constraint"
                    + " \"appointment_vehicle_customer_fk\"",
                "23503"));

    assertThat(DatabaseConflicts.toDomainException(failure, BOOKING, PAIR)).isSameAs(failure);
  }
}
