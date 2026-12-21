package com.example.scheduler.appointment.infrastructure;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentId;
import com.example.scheduler.appointment.domain.AppointmentStatus;
import com.example.scheduler.appointment.domain.BayId;
import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.CustomerId;
import com.example.scheduler.appointment.domain.DealershipId;
import com.example.scheduler.appointment.domain.KeyedAppointment;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.RequestFingerprint;
import com.example.scheduler.appointment.domain.ResourcePair;
import com.example.scheduler.appointment.domain.ServiceTypeId;
import com.example.scheduler.appointment.domain.TechnicianId;
import com.example.scheduler.appointment.domain.TimeSlot;
import com.example.scheduler.appointment.domain.VehicleId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Row of {@code appointment}. The generated {@code period} column is left to the database. */
@Entity
@Table(name = "appointment")
class AppointmentEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(name = "dealership_id", nullable = false)
  private UUID dealershipId;

  @Column(name = "customer_id", nullable = false)
  private UUID customerId;

  @Column(name = "vehicle_id", nullable = false)
  private UUID vehicleId;

  @Column(name = "service_type_id", nullable = false)
  private UUID serviceTypeId;

  @Column(name = "service_bay_id", nullable = false)
  private UUID serviceBayId;

  @Column(name = "technician_id", nullable = false)
  private UUID technicianId;

  @Column(name = "start_at", nullable = false)
  private Instant startAt;

  @Column(name = "end_at", nullable = false)
  private Instant endAt;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false)
  private AppointmentStatus status;

  // Both set, or both null: the table's CHECK appointment_idempotency_pair_ck.
  @Column(name = "idempotency_key")
  private @Nullable String idempotencyKey;

  @Column(name = "request_fingerprint")
  private @Nullable String requestFingerprint;

  protected AppointmentEntity() {}

  /** A confirmed appointment for the planned booking on the chosen bay and technician. */
  static AppointmentEntity confirmed(PlannedBooking booking, ResourcePair pair) {
    BookingRequest request = booking.request();
    AppointmentEntity entity = new AppointmentEntity();
    entity.dealershipId = request.dealershipId().value();
    entity.customerId = request.customerId().value();
    entity.vehicleId = request.vehicleId().value();
    entity.serviceTypeId = request.serviceTypeId().value();
    entity.serviceBayId = pair.bayId().value();
    entity.technicianId = pair.technicianId().value();
    entity.startAt = booking.slot().start();
    entity.endAt = booking.slot().end();
    entity.status = AppointmentStatus.CONFIRMED;
    booking
        .idempotency()
        .ifPresent(keyed -> {
          entity.idempotencyKey = keyed.key().value();
          entity.requestFingerprint = keyed.fingerprint().value();
        });
    return entity;
  }

  /** The appointment with the fingerprint stored next to its key; only for a keyed row. */
  KeyedAppointment toKeyedDomain() {
    return new KeyedAppointment(
        toDomain(), new RequestFingerprint(Objects.requireNonNull(requestFingerprint)));
  }

  Appointment toDomain() {
    return new Appointment(
        new AppointmentId(id),
        new DealershipId(dealershipId),
        new CustomerId(customerId),
        new VehicleId(vehicleId),
        new ServiceTypeId(serviceTypeId),
        new BayId(serviceBayId),
        new TechnicianId(technicianId),
        new TimeSlot(startAt, endAt),
        status);
  }
}
