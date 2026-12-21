package com.example.scheduler.appointment.infrastructure;

import com.example.scheduler.appointment.domain.IdempotencyKeyConflictException;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.ResourcePair;
import com.example.scheduler.appointment.domain.SlotTakenException;
import com.example.scheduler.appointment.domain.VehicleAlreadyBookedException;
import java.sql.SQLException;
import java.util.Optional;
import org.springframework.dao.DataAccessException;

/**
 * Turns a failed appointment insert into the domain exception the booking service reacts to
 * (system-design.md Section 6.3). Reads the SQLState and the constraint name from the underlying
 * {@link SQLException}, so no driver type is needed at compile time. PostgreSQL names the
 * constraint in the message; it is matched without the quotes around it, which the server's message
 * locale may translate.
 */
final class DatabaseConflicts {

  private static final String EXCLUSION_VIOLATION = "23P01";
  private static final String UNIQUE_VIOLATION = "23505";
  private static final String DEADLOCK = "40P01";
  private static final String SERIALIZATION_FAILURE = "40001";

  private static final String BAY_OVERLAP = "appointment_no_bay_overlap";
  private static final String TECHNICIAN_OVERLAP = "appointment_no_technician_overlap";
  private static final String VEHICLE_OVERLAP = "appointment_no_vehicle_overlap";
  private static final String IDEMPOTENCY_KEY = "appointment_idempotency_key_uq";

  /**
   * The reason of a lost race that names no constraint: PostgreSQL aborted the transaction to break
   * a deadlock or a serialization conflict. The SQLState stays in the cause.
   */
  private static final String ABORTED = "deadlock";

  private DatabaseConflicts() {}

  /**
   * The domain exception for the failure, with the failure as its cause, or {@code failure} itself
   * when it is not a known conflict.
   */
  static RuntimeException toDomainException(
      DataAccessException failure, PlannedBooking booking, ResourcePair pair) {
    Optional<SQLException> cause = sqlException(failure);
    if (cause.isEmpty()) {
      return failure;
    }
    String sqlState = String.valueOf(cause.get().getSQLState());
    String message = String.valueOf(cause.get().getMessage());
    return switch (sqlState) {
      case DEADLOCK, SERIALIZATION_FAILURE -> new SlotTakenException(pair, ABORTED, failure);
      case EXCLUSION_VIOLATION -> exclusionConflict(failure, message, booking, pair);
      case UNIQUE_VIOLATION ->
          names(message, IDEMPOTENCY_KEY) ? new IdempotencyKeyConflictException(failure) : failure;
      default -> failure;
    };
  }

  private static RuntimeException exclusionConflict(
      DataAccessException failure, String message, PlannedBooking booking, ResourcePair pair) {
    if (names(message, BAY_OVERLAP)) {
      return new SlotTakenException(pair, BAY_OVERLAP, failure);
    }
    if (names(message, TECHNICIAN_OVERLAP)) {
      return new SlotTakenException(pair, TECHNICIAN_OVERLAP, failure);
    }
    if (names(message, VEHICLE_OVERLAP)) {
      return VehicleAlreadyBookedException.onInsert(
          booking.request().vehicleId(), booking.slot(), failure);
    }
    return failure;
  }

  private static boolean names(String message, String constraint) {
    return message.contains(constraint);
  }

  /** The first {@link SQLException} in the cause chain, below Spring's and Hibernate's wrappers. */
  private static Optional<SQLException> sqlException(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql) {
        return Optional.of(sql);
      }
    }
    return Optional.empty();
  }
}
