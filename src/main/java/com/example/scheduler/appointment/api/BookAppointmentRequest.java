package com.example.scheduler.appointment.api;

import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.CustomerId;
import com.example.scheduler.appointment.domain.DealershipId;
import com.example.scheduler.appointment.domain.ServiceTypeId;
import com.example.scheduler.appointment.domain.VehicleId;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.OffsetDateTime;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Body of {@code POST /api/v1/appointments}. */
@Schema(description = "A request to book one service appointment.")
public record BookAppointmentRequest(
    @Schema(
            description = "Customer who books; must own the vehicle.",
            example = "60000000-0000-0000-0000-000000000001")
        @NotNull
        UUID customerId,
    @Schema(
            description = "Vehicle to be serviced.",
            example = "70000000-0000-0000-0000-000000000002")
        @NotNull
        UUID vehicleId,
    @Schema(
            description =
                "Service to perform; its fixed duration decides when the appointment ends.",
            example = "30000000-0000-0000-0000-000000000001")
        @NotNull
        UUID serviceTypeId,
    @Schema(
            description = "Dealership where the service takes place.",
            example = "10000000-0000-0000-0000-000000000001")
        @NotNull
        UUID dealershipId,
    @Schema(
            description =
                "Desired start, later than now and at most one year ahead, as an ISO-8601 date-time"
                    + " with an explicit offset (Z or ±hh:mm). Digits finer than a microsecond are"
                    + " cut off. Replace the example date once it is outside that range.",
            example = "2027-06-07T10:00:00Z")
        @NotNull
        @JsonDeserialize(using = OffsetDateTimeText.class)
        OffsetDateTime startAt) {

  BookingRequest toDomain() {
    return new BookingRequest(
        new CustomerId(customerId),
        new VehicleId(vehicleId),
        new ServiceTypeId(serviceTypeId),
        new DealershipId(dealershipId),
        startAt.toInstant());
  }
}
