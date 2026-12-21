package com.example.scheduler.appointment.infrastructure;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentId;
import com.example.scheduler.appointment.domain.AppointmentStore;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.ResourcePair;
import java.util.Optional;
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
    // Flush now, so a constraint violation is raised here rather than at commit.
    // TODO: translate bay, technician and vehicle overlap violations into domain exceptions
    return repository.saveAndFlush(entity).toDomain();
  }

  @Override
  public Optional<Appointment> findById(AppointmentId id) {
    return repository.findById(id.value()).map(AppointmentEntity::toDomain);
  }
}
