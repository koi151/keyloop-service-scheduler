package com.example.scheduler.appointment.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.BookingFixture;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class GetAppointmentIT {

  @LocalServerPort int port;
  @Autowired JdbcTemplate jdbc;

  private BookingFixture fixture;
  private ApiClient api;

  @BeforeEach
  void setUp() {
    fixture = BookingFixture.create(jdbc);
    api = new ApiClient(port);
  }

  @AfterEach
  void tearDown() {
    api.close();
    fixture.delete();
  }

  @Test
  @DisplayName("AC-19: the Location of a booking returns 200 with the same appointment")
  void readsBookedAppointmentById() {
    HttpResponse<String> booked =
        api.postJson("/api/v1/appointments", fixture.bookingJson("2030-01-07T09:00:00Z"));
    String location = booked.headers().firstValue("Location").orElseThrow();

    HttpResponse<String> read = api.get(location);

    assertThat(read.statusCode()).isEqualTo(200);
    DocumentContext body = JsonPath.parse(read.body());
    assertThat(body.read("$.id", String.class)).isEqualTo(JsonPath.read(booked.body(), "$.id"));
    assertThat(body.read("$.dealershipId", String.class))
        .isEqualTo(fixture.dealershipId.toString());
    assertThat(body.read("$.customerId", String.class)).isEqualTo(fixture.customerId.toString());
    assertThat(body.read("$.vehicleId", String.class)).isEqualTo(fixture.vehicleId.toString());
    assertThat(body.read("$.serviceTypeId", String.class))
        .isEqualTo(fixture.serviceTypeId.toString());
    assertThat(body.read("$.serviceBayId", String.class)).isEqualTo(fixture.bayId.toString());
    assertThat(body.read("$.technicianId", String.class))
        .isEqualTo(fixture.technicianId.toString());
    assertThat(body.read("$.startAt", String.class)).isEqualTo("2030-01-07T09:00:00Z");
    assertThat(body.read("$.endAt", String.class)).isEqualTo("2030-01-07T10:00:00Z");
    assertThat(body.read("$.status", String.class)).isEqualTo("CONFIRMED");
  }

  @Test
  @DisplayName("AC-19: an unknown appointment id gives 404 not-found naming the appointment")
  void returnsNotFoundForUnknownAppointment() {
    UUID unknown = UUID.randomUUID();

    HttpResponse<String> response = api.get("/api/v1/appointments/" + unknown);

    assertThat(response.statusCode()).isEqualTo(404);
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(type -> assertThat(type).startsWith("application/problem+json"));
    DocumentContext body = JsonPath.parse(response.body());
    assertThat(body.read("$.type", String.class)).isEqualTo("/problems/not-found");
    assertThat(body.read("$.resource", String.class)).isEqualTo("appointment");
    assertThat(body.read("$.id", String.class)).isEqualTo(unknown.toString());
  }

  @Test
  @DisplayName("AC-15: an appointment id that is not a UUID gives invalid-request naming the id")
  void rejectsIdThatIsNotUuid() {
    HttpResponse<String> response = api.get("/api/v1/appointments/not-a-uuid");

    assertThat(response.statusCode()).isEqualTo(400);
    DocumentContext body = JsonPath.parse(response.body());
    assertThat(body.read("$.type", String.class)).isEqualTo("/problems/invalid-request");
    assertThat(body.read("$.errors[0].field", String.class)).isEqualTo("id");
    assertThat(body.read("$.errors[0].message", String.class)).isEqualTo("must be a UUID");
  }
}
