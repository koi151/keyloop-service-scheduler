package com.example.scheduler.appointment.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.appointment.domain.IdempotencyKey;
import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.BookingFixture;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Requests sent with an {@code Idempotency-Key}, one after another (spec BR-11). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class IdempotencyIT {

  private static final String PATH = "/api/v1/appointments";
  private static final String TEN = "2030-01-07T10:00:00Z";

  @LocalServerPort int port;
  @Autowired JdbcTemplate jdbc;

  private BookingFixture fixture;
  private ApiClient api;
  private String key;

  @BeforeEach
  void setUp() {
    fixture = BookingFixture.create(jdbc);
    api = new ApiClient(port);
    key = "key-" + UUID.randomUUID();
  }

  @AfterEach
  void tearDown() {
    api.close();
    fixture.delete();
  }

  @ParameterizedTest(name = "length {0}")
  @ValueSource(ints = {0, 256})
  @DisplayName("AC-15: an empty key or one longer than 255 characters gives invalid-request")
  void rejectsEmptyOrTooLongIdempotencyKey(int length) {
    HttpResponse<String> response =
        api.postJson(PATH, fixture.bookingJson(TEN), "k".repeat(length));

    assertThat(response.statusCode()).isEqualTo(400);
    DocumentContext body = JsonPath.parse(response.body());
    assertThat(body.read("$.type", String.class)).isEqualTo("/problems/invalid-request");
    List<String> fields = body.read("$.errors[*].field");
    assertThat(fields).containsExactly("Idempotency-Key");
    assertThat(fixture.appointmentCount()).isZero();
  }

  @Test
  @DisplayName(
      "AC-16: the same body again with the same 255-character key gives 200 with the same"
          + " appointment and Location, even with ids in upper case and the start in another"
          + " offset (BR-11); no new row")
  void replaysOriginalAppointmentForSameKeyAndBody() {
    String longestKey =
        (key + "k".repeat(IdempotencyKey.MAX_LENGTH)).substring(0, IdempotencyKey.MAX_LENGTH);
    HttpResponse<String> first = api.postJson(PATH, fixture.bookingJson(TEN), longestKey);
    HttpResponse<String> again =
        api.postJson(
            PATH,
            fixture.bookingJson(
                Map.of(
                    "customerId", upperCase(fixture.customerId),
                    "vehicleId", upperCase(fixture.vehicleId),
                    "serviceTypeId", upperCase(fixture.serviceTypeId),
                    "dealershipId", upperCase(fixture.dealershipId),
                    "startAt", "2030-01-07T11:00:00+01:00")),
            longestKey);

    assertThat(first.statusCode()).isEqualTo(201);
    assertThat(again.statusCode()).isEqualTo(200);
    assertThat(id(again)).isEqualTo(id(first));
    assertThat(again.headers().firstValue("Location"))
        .isEqualTo(first.headers().firstValue("Location"));
    assertThat(fixture.appointmentCount()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "AC-24, BR-10: nanoseconds in the start are cut to microseconds: the booking, a read and a"
          + " replay sent with microseconds show the same start")
  void cutsStartToMicrosecondsBeforeStoringAndComparing() {
    // PostgreSQL alone would round .123456789 up to .123457.
    String microseconds = "2030-01-07T10:00:00.123456Z";

    HttpResponse<String> booked =
        api.postJson(PATH, fixture.bookingJson("2030-01-07T10:00:00.123456789Z"), key);
    HttpResponse<String> read = api.get(PATH + "/" + id(booked));
    HttpResponse<String> replayed = api.postJson(PATH, fixture.bookingJson(microseconds), key);

    assertThat(replayed.statusCode()).isEqualTo(200);
    assertThat(List.of(booked, read, replayed))
        .extracting(response -> JsonPath.parse(response.body()).read("$.startAt", String.class))
        .containsOnly(microseconds);
  }

  @Test
  @DisplayName("AC-17: a different body with a used key gives idempotency-key-reused; no new row")
  void rejectsSameKeyWithDifferentBody() {
    assertThat(api.postJson(PATH, fixture.bookingJson(TEN), key).statusCode()).isEqualTo(201);

    HttpResponse<String> reused =
        api.postJson(PATH, fixture.bookingJson("2030-01-07T14:00:00Z"), key);

    assertThat(reused.statusCode()).isEqualTo(422);
    assertThat(JsonPath.parse(reused.body()).read("$.type", String.class))
        .isEqualTo("/problems/idempotency-key-reused");
    assertThat(fixture.appointmentCount()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "AC-20: a request whose booking failed with 409 leaves the key free for another start")
  void failedRequestDoesNotReserveTheKey() {
    fixture.addAppointment(fixture.bayId, fixture.technicianId, TEN, "2030-01-07T11:00:00Z");
    assertThat(api.postJson(PATH, fixture.bookingJson(TEN), key).statusCode()).isEqualTo(409);

    HttpResponse<String> retried =
        api.postJson(PATH, fixture.bookingJson("2030-01-07T14:00:00Z"), key);

    assertThat(retried.statusCode()).isEqualTo(201);
  }

  @Test
  @DisplayName(
      "Spec 6.1: the key is checked before existence, so a reused key with an unknown vehicle"
          + " gives 422, not 404")
  void checksKeyBeforeExistence() {
    assertThat(api.postJson(PATH, fixture.bookingJson(TEN), key).statusCode()).isEqualTo(201);

    HttpResponse<String> reused =
        api.postJson(PATH, fixture.bookingJson(Map.of("vehicleId", UUID.randomUUID())), key);

    assertThat(reused.statusCode()).isEqualTo(422);
    assertThat(JsonPath.parse(reused.body()).read("$.type", String.class))
        .isEqualTo("/problems/idempotency-key-reused");
  }

  private static String upperCase(UUID id) {
    return id.toString().toUpperCase(Locale.ROOT);
  }

  private static String id(HttpResponse<String> response) {
    return JsonPath.parse(response.body()).read("$.id", String.class);
  }
}
