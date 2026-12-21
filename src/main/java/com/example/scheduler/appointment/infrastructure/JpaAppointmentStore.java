package com.example.scheduler.appointment.infrastructure;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentId;
import com.example.scheduler.appointment.domain.AppointmentStore;
import com.example.scheduler.appointment.domain.IdempotencyKey;
import com.example.scheduler.appointment.domain.KeyedAppointment;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.ResourcePair;
import com.example.scheduler.appointment.domain.TimeSlot;
import com.example.scheduler.appointment.domain.VehicleId;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;

@Component
class JpaAppointmentStore implements AppointmentStore {

  private final AppointmentJpaRepository repository;

  JpaAppointmentStore(AppointmentJpaRepository repository) {
    this.repository = repository;
  }

  @Override
  public Appointment insert(PlannedBooking booking, ResourcePair pair) {
    AppointmentEntity entity = AppointmentEntity.confirmed(booking, pair);
    try {
      // Flush now, so a constraint violation is raised here rather than at commit.
      return repository.saveAndFlush(entity).toDomain();
    } catch (DataIntegrityViolationException | PessimisticLockingFailureException failure) {
      // Never return normally: the transaction is already rollback-only (system-design.md 6.3).
      throw DatabaseConflicts.toDomainException(failure, booking, pair);
    }
  }

  @Override
  public Optional<Appointment> findById(AppointmentId id) {
    return repository.findById(id.value()).map(AppointmentEntity::toDomain);
  }

  @Override
  public Optional<KeyedAppointment> findByKey(IdempotencyKey key) {
    return repository.findByIdempotencyKey(key.value()).map(AppointmentEntity::toKeyedDomain);
  }

  @Override
  public boolean vehicleIsBooked(VehicleId vehicleId, TimeSlot slot) {
    return repository.vehicleHasActiveOverlap(vehicleId.value(), slot.start(), slot.end());
  }
}
