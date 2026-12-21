package com.example.scheduler.appointment.infrastructure;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentId;
import com.example.scheduler.appointment.domain.AppointmentStatus;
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
    var request = booking.request();
    var entity =
        new AppointmentEntity(
            request.dealershipId().value(),
            request.customerId().value(),
            request.vehicleId().value(),
            request.serviceTypeId().value(),
            pair.bayId().value(),
            pair.technicianId().value(),
            booking.slot().start(),
            booking.slot().end(),
            AppointmentStatus.CONFIRMED);
    // Flush now, so a constraint violation is raised here rather than at commit.
    // TODO: translate bay, technician and vehicle overlap violations into domain exceptions
    return repository.saveAndFlush(entity).toDomain();
  }

  @Override
  public Optional<Appointment> findById(AppointmentId id) {
    return repository.findById(id.value()).map(AppointmentEntity::toDomain);
  }
}
