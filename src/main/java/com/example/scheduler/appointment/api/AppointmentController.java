package com.example.scheduler.appointment.api;

import com.example.scheduler.appointment.application.BookAppointmentService;
import com.example.scheduler.appointment.application.BookingProgress;
import com.example.scheduler.appointment.application.BookingResult;
import com.example.scheduler.appointment.application.GetAppointmentService;
import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentId;
import com.example.scheduler.appointment.domain.IdempotencyKey;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = AppointmentController.BASE_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "appointments", description = "Book service appointments and read them back.")
class AppointmentController {

  static final String BASE_PATH = "/api/v1/appointments";
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

  private final BookAppointmentService bookAppointment;
  private final GetAppointmentService getAppointment;

  AppointmentController(
      BookAppointmentService bookAppointment, GetAppointmentService getAppointment) {
    this.bookAppointment = bookAppointment;
    this.getAppointment = getAppointment;
  }

  @PostMapping
  @Operation(
      operationId = "bookAppointment",
      summary = "Book a service appointment",
      description =
          "Books the service for the vehicle at the dealership, starting at the requested time"
              + " and ending after the service type's duration. The booking is confirmed only if"
              + " one service bay and one technician of that dealership are both free for the"
              + " whole interval; the response has the ids of the bay and technician that were reserved.")
  @ApiResponse(
      responseCode = "201",
      description = "Booked. The body is the new appointment.",
      headers =
          @Header(
              name = "Location",
              description = "URL of the new appointment.",
              schema = @Schema(type = "string", format = "uri-reference")))
  @ApiResponse(
      responseCode = "200",
      description =
          "Already booked: an earlier request with the same `Idempotency-Key` and the same body"
              + " booked this appointment. Nothing new was stored.",
      headers =
          @Header(
              name = "Location",
              description = "URL of the appointment.",
              schema = @Schema(type = "string", format = "uri-reference")))
  @ApiResponse(
      responseCode = "400",
      description =
          "The request cannot succeed as sent; the `type` says what to change:\n\n"
              + "- `/problems/invalid-request`: malformed body, missing field, id that is not a"
              + " UUID, `startAt` without offset, or an `Idempotency-Key` of the wrong length. The"
              + " extra member `errors` names"
              + " every missing field, or the first value that could not be parsed. Fix the request.\n"
              + "- `/problems/start-not-in-future`: the start is not later than now. Choose a"
              + " later time.\n"
              + "- `/problems/start-too-far-ahead`: the start is more than one year from now."
              + " Choose an earlier time.\n"
              + "- `/problems/outside-opening-hours`: the appointment does not fit inside one"
              + " opening window of the dealership, in its local time, or the dealership is"
              + " closed that day. Choose another time.\n"
              + "- `/problems/vehicle-not-owned`: the vehicle belongs to another customer. Fix"
              + " the customer or vehicle.",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ProblemDetail.class),
              examples = {
                @ExampleObject(
                    name = "invalid-request",
                    value =
                        """
                        {
                          "type": "/problems/invalid-request",
                          "title": "Invalid request",
                          "status": 400,
                          "detail": "The request is invalid; see errors for each field.",
                          "errors": [
                            { "field": "startAt", "message": "must not be null" },
                            { "field": "vehicleId", "message": "must not be null" }
                          ]
                        }
                        """),
                @ExampleObject(
                    name = "start-not-in-future",
                    value =
                        """
                        {
                          "type": "/problems/start-not-in-future",
                          "title": "Start is not in the future",
                          "status": 400,
                          "detail": "The start 2020-01-06T10:00:00Z is not later than now."
                        }
                        """),
                @ExampleObject(
                    name = "start-too-far-ahead",
                    value =
                        """
                        {
                          "type": "/problems/start-too-far-ahead",
                          "title": "Start is too far ahead",
                          "status": 400,
                          "detail": "The start 2040-01-02T10:00:00Z is later than 2030-12-22T09:30:00Z, one year from now."
                        }
                        """),
                @ExampleObject(
                    name = "outside-opening-hours",
                    value =
                        """
                        {
                          "type": "/problems/outside-opening-hours",
                          "title": "Outside opening hours",
                          "status": 400,
                          "detail": "The appointment from 2030-01-07T17:30:00Z to 2030-01-07T18:30:00Z is not inside one opening window of the dealership."
                        }
                        """),
                @ExampleObject(
                    name = "vehicle-not-owned",
                    value =
                        """
                        {
                          "type": "/problems/vehicle-not-owned",
                          "title": "Vehicle not owned by customer",
                          "status": 400,
                          "detail": "Vehicle 70000000-0000-0000-0000-000000000002 does not belong to customer 60000000-0000-0000-0000-000000000003."
                        }
                        """)
              }))
  @ApiResponse(
      responseCode = "404",
      description =
          "Type `/problems/not-found`: the dealership, service type, customer or vehicle does"
              + " not exist, checked in that order. The extra members `resource` (`dealership`,"
              + " `serviceType`, `customer` or `vehicle`) and `id` name the first one missing."
              + " Fix the id; retrying will not help.",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ProblemDetail.class),
              examples =
                  @ExampleObject(
                      value =
                          """
                          {
                            "type": "/problems/not-found",
                            "title": "Resource not found",
                            "status": 404,
                            "detail": "No vehicle with id 9b2f6c1e-4a51-4c33-9a1e-2f0d6b7c8e90.",
                            "resource": "vehicle",
                            "id": "9b2f6c1e-4a51-4c33-9a1e-2f0d6b7c8e90"
                          }
                          """)))
  @ApiResponse(
      responseCode = "409",
      description =
          "The slot cannot be booked; the `type` says why:\n\n"
              + "- `/problems/slot-unavailable`: no service bay of the dealership is free for the"
              + " whole interval together with a free technician who holds every skill the"
              + " service type requires, or concurrent bookings took the free ones first."
              + " Choose another time or dealership; retrying the same"
              + " request is allowed but will usually fail again.\n"
              + "- `/problems/vehicle-already-booked`: the vehicle already has an appointment"
              + " overlapping the interval, at this or another dealership. Pick another time,"
              + " or keep the existing appointment.",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ProblemDetail.class),
              examples = {
                @ExampleObject(
                    name = "slot-unavailable",
                    value =
                        """
                        {
                          "type": "/problems/slot-unavailable",
                          "title": "Slot unavailable",
                          "status": 409,
                          "detail": "No service bay and qualified technician are both free from 2030-01-07T10:00:00Z to 2030-01-07T11:00:00Z."
                        }
                        """),
                @ExampleObject(
                    name = "vehicle-already-booked",
                    value =
                        """
                        {
                          "type": "/problems/vehicle-already-booked",
                          "title": "Vehicle already booked",
                          "status": 409,
                          "detail": "Vehicle 70000000-0000-0000-0000-000000000001 already has an appointment overlapping 2030-01-07T10:00:00Z to 2030-01-07T11:00:00Z."
                        }
                        """)
              }))
  @ApiResponse(
      responseCode = "422",
      description =
          "Type `/problems/idempotency-key-reused`: the `Idempotency-Key` already booked an"
              + " appointment for a different body. Use a new key for a new request.",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ProblemDetail.class),
              examples =
                  @ExampleObject(
                      value =
                          """
                          {
                            "type": "/problems/idempotency-key-reused",
                            "title": "Idempotency key reused",
                            "status": 422,
                            "detail": "The Idempotency-Key was already used for a different request; use a new key."
                          }
                          """)))
  ResponseEntity<AppointmentResponse> book(
      @Valid @RequestBody BookAppointmentRequest request,
      @Parameter(
              description =
                  "Optional, chosen by the client. Sending the same request again with the same"
                      + " key returns the appointment it booked (200) instead of booking again;"
                      + " the same key with a different request is rejected (422). Requests are"
                      + " the same when their five fields are equal: ids in any letter case,"
                      + " `startAt` as the same instant in any offset, to the microsecond. A request that failed"
                      + " stored nothing, so its key can be used again.")
          @RequestHeader(name = IDEMPOTENCY_KEY, required = false)
          @Size(min = 1, max = IdempotencyKey.MAX_LENGTH)
          @Nullable String idempotencyKey,
      @Parameter(hidden = true) @RequestAttribute(BookingObservationInterceptor.PROGRESS)
          BookingProgress progress) {
    BookingResult result =
        bookAppointment.book(
            request.toDomain(),
            Optional.ofNullable(idempotencyKey).map(IdempotencyKey::new),
            progress);
    Appointment appointment = result.appointment();
    URI location = URI.create(BASE_PATH + "/" + appointment.id().value());
    AppointmentResponse body = AppointmentResponse.from(appointment);
    return switch (result) {
      case BookingResult.Created _ -> ResponseEntity.created(location).body(body);
      case BookingResult.Replayed _ -> ResponseEntity.ok().location(location).body(body);
    };
  }

  @GetMapping("/{id}")
  @Operation(
      operationId = "getAppointment",
      summary = "Read an appointment",
      description = "Returns the appointment with this id.")
  @ApiResponse(responseCode = "200", description = "The appointment.")
  @ApiResponse(
      responseCode = "400",
      description =
          "Type `/problems/invalid-request`: the id is not a UUID. The extra member `errors`"
              + " names the field `id`. Fix the id.",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ProblemDetail.class),
              examples =
                  @ExampleObject(
                      value =
                          """
                          {
                            "type": "/problems/invalid-request",
                            "title": "Invalid request",
                            "status": 400,
                            "detail": "The request is invalid; see errors for each field.",
                            "errors": [ { "field": "id", "message": "must be a UUID" } ]
                          }
                          """)))
  @ApiResponse(
      responseCode = "404",
      description =
          "Type `/problems/not-found`: no appointment has this id. The extra members `resource`"
              + " (here `appointment`) and `id` name what was not found. Check the id; retrying"
              + " will not help.",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ProblemDetail.class),
              examples =
                  @ExampleObject(
                      value =
                          """
                          {
                            "type": "/problems/not-found",
                            "title": "Resource not found",
                            "status": 404,
                            "detail": "No appointment with id 9b2f6c1e-4a51-4c33-9a1e-2f0d6b7c8e90.",
                            "resource": "appointment",
                            "id": "9b2f6c1e-4a51-4c33-9a1e-2f0d6b7c8e90"
                          }
                          """)))
  AppointmentResponse get(@PathVariable UUID id) {
    return AppointmentResponse.from(getAppointment.get(new AppointmentId(id)));
  }
}
