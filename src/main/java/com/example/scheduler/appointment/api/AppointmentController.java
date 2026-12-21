package com.example.scheduler.appointment.api;

import com.example.scheduler.appointment.application.BookAppointmentService;
import com.example.scheduler.appointment.application.GetAppointmentService;
import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = AppointmentController.BASE_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "appointments", description = "Book service appointments and read them back.")
class AppointmentController {

  static final String BASE_PATH = "/api/v1/appointments";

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
              + " whole interval; the response names the bay and technician that were reserved.")
  @ApiResponse(
      responseCode = "201",
      description = "Booked. The body is the new appointment.",
      headers =
          @Header(
              name = "Location",
              description = "URL of the new appointment.",
              schema = @Schema(type = "string", format = "uri-reference")))
  ResponseEntity<AppointmentResponse> book(@Valid @RequestBody BookAppointmentRequest request) {
    Appointment appointment = bookAppointment.book(request.toDomain());
    return ResponseEntity.created(URI.create(BASE_PATH + "/" + appointment.id().value()))
        .body(AppointmentResponse.from(appointment));
  }

  @GetMapping("/{id}")
  @Operation(
      operationId = "getAppointment",
      summary = "Read an appointment",
      description = "Returns the appointment with this id.")
  @ApiResponse(responseCode = "200", description = "The appointment.")
  @ApiResponse(
      responseCode = "404",
      description =
          "Type `/problems/not-found`: no appointment has this id. The extra members `resource`"
              + " (here `appointment`) and `id` name what was not found. Check the id; retrying"
              + " will not help.",
      content =
          @Content(
              mediaType = "application/problem+json",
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
                            "instance": "/api/v1/appointments/9b2f6c1e-4a51-4c33-9a1e-2f0d6b7c8e90",
                            "resource": "appointment",
                            "id": "9b2f6c1e-4a51-4c33-9a1e-2f0d6b7c8e90"
                          }
                          """)))
  AppointmentResponse get(@PathVariable UUID id) {
    return AppointmentResponse.from(getAppointment.get(new AppointmentId(id)));
  }
}
