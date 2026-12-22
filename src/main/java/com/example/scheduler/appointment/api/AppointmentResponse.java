package com.example.scheduler.appointment.api;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** An appointment as returned to clients. */
@Schema(requiredMode = REQUIRED, description = "A booked appointment.")
public record AppointmentResponse(
    @Schema(
            requiredMode = REQUIRED,
            description = "Appointment id; also the last segment of its URL.")
        UUID id,
    @Schema(requiredMode = REQUIRED, description = "Dealership where the service takes place.")
        UUID dealershipId,
    @Schema(requiredMode = REQUIRED, description = "Customer who booked.") UUID customerId,
    @Schema(requiredMode = REQUIRED, description = "Vehicle to be serviced.") UUID vehicleId,
    @Schema(requiredMode = REQUIRED, description = "Service to perform.") UUID serviceTypeId,
    @Schema(
            requiredMode = REQUIRED,
            description = "Service bay reserved for the whole appointment.")
        UUID serviceBayId,
    @Schema(requiredMode = REQUIRED, description = "Technician assigned for the whole appointment.")
        UUID technicianId,
    @Schema(
            requiredMode = REQUIRED,
            description = "Start, in UTC.",
            example = "2027-06-07T10:00:00Z")
        Instant startAt,
    @Schema(
            requiredMode = REQUIRED,
            description =
                "End, in UTC: start plus the service duration. The appointment occupies its bay"
                    + " and technician up to, but not including, this instant, so another"
                    + " appointment may start exactly then.",
            example = "2027-06-07T11:00:00Z")
        Instant endAt,
    @Schema(requiredMode = REQUIRED, description = "CONFIRMED for every new appointment.")
        AppointmentStatus status) {

  static AppointmentResponse from(Appointment appointment) {
    return new AppointmentResponse(
        appointment.id().value(),
        appointment.dealershipId().value(),
        appointment.customerId().value(),
        appointment.vehicleId().value(),
        appointment.serviceTypeId().value(),
        appointment.bayId().value(),
        appointment.technicianId().value(),
        appointment.slot().start(),
        appointment.slot().end(),
        appointment.status());
  }
}
