package com.example.scheduler.appointment.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.BookingFixture;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import com.jayway.jsonpath.JsonPath;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Parallel bookings for overlapping slots, released together by a latch, on real PostgreSQL: every
 * free pair is used, the others get the documented 409, and nobody gets a 5xx (spec BR-4, BR-7,
 * BR-9).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class ConcurrentBookingIT {

  private static final String PATH = "/api/v1/appointments";
  private static final int PARALLEL_REQUESTS = 8;
  private static final String TEN = "2030-01-07T10:00:00Z";

  /** Bookings that make each other wait for deadlock detection take a second per wait or more. */
  private static final Duration BURST_LIMIT = Duration.ofSeconds(5);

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
  @DisplayName(
      "AC-5: one bay and one technician, 8 parallel requests for different vehicles: exactly one"
          + " 201, the rest 409 slot-unavailable, one row")
  void exactlyOneOfManyParallelRequestsWinsTheOnlyBay() throws Exception {
    List<HttpResponse<String>> responses = bookInParallel(PARALLEL_REQUESTS);

    assertThat(responses).filteredOn(response -> response.statusCode() == 201).hasSize(1);
    assertThat(responses)
        .filteredOn(response -> response.statusCode() != 201)
        .hasSize(PARALLEL_REQUESTS - 1)
        .allSatisfy(response -> {
          assertThat(response.statusCode()).isEqualTo(409);
          assertThat(JsonPath.parse(response.body()).read("$.type", String.class))
              .isEqualTo("/problems/slot-unavailable");
        });
    assertThat(fixture.appointmentCount()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "AC-6: two bays and two technicians, two parallel requests: both 201, with different bays"
          + " and different technicians")
  void twoParallelRequestsBothSucceedWithTwoBaysAndTwoTechnicians() throws Exception {
    fixture.addBay("BAY-2");
    fixture.addTechnician("T-02");

    List<HttpResponse<String>> responses = bookInParallel(2);

    assertAllBookedOnDistinctPairs(responses);
  }

  @Test
  @DisplayName(
      "AC-21: 10 free bays and technicians, 10 parallel requests: all 201 in reasonable time, each"
          + " with its own bay and technician")
  void parallelRequestsUseEveryFreePair() throws Exception {
    for (int i = 2; i <= 10; i++) {
      fixture.addBay("BAY-%02d".formatted(i));
      fixture.addTechnician("T-%02d".formatted(i));
    }

    long start = System.nanoTime();
    List<HttpResponse<String>> responses = bookInParallel(10);
    Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

    assertAllBookedOnDistinctPairs(responses);
    assertThat(elapsed).isLessThan(BURST_LIMIT);
  }

  @Test
  @DisplayName(
      "AC-21: 10 free bays but only 5 of 10 technicians qualified, 5 parallel requests: all 201,"
          + " each with its own bay and its own qualified technician")
  void parallelRequestsUseEveryQualifiedTechnician() throws Exception {
    UUID skill = fixture.addSkill();
    fixture.requireSkill(skill);
    List<String> qualified = new ArrayList<>();
    for (int i = 2; i <= 10; i++) {
      fixture.addBay("BAY-%02d".formatted(i));
      UUID technician = fixture.addTechnician("T-%02d".formatted(i));
      if (i % 2 == 0) {
        fixture.grantSkill(technician, skill);
        qualified.add(technician.toString());
      }
    }

    List<HttpResponse<String>> responses = bookInParallel(5);

    assertAllBookedOnDistinctPairs(responses);
    assertThat(responses)
        .extracting(response -> read(response, "$.technicianId"))
        .containsExactlyInAnyOrderElementsOf(qualified);
  }

  @Test
  @DisplayName(
      "AC-22: one free pair, two identical parallel requests without a key: one 201, the other"
          + " vehicle-already-booked, since the vehicle is checked before availability")
  void parallelRequestsForSameVehicleAndOnlyPairReportTheVehicle() throws Exception {
    String body = fixture.bookingJson(TEN);

    List<HttpResponse<String>> responses =
        sendInParallel(List.of(() -> api.postJson(PATH, body), () -> api.postJson(PATH, body)));

    assertOneBookedAndOneVehicleConflict(responses);
    assertThat(fixture.appointmentCount()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "AC-9: two parallel requests for the same vehicle at 10:00 and 10:30, with two free pairs:"
          + " one 201, one 409 vehicle-already-booked, one row")
  void parallelRequestsForSameVehicleGiveOneBookingAndOneVehicleConflict() throws Exception {
    fixture.addBay("BAY-2");
    fixture.addTechnician("T-02");

    List<HttpResponse<String>> responses =
        sendInParallel(
            List.of(
                () -> api.postJson(PATH, fixture.bookingJson(TEN)),
                () -> api.postJson(PATH, fixture.bookingJson("2030-01-07T10:30:00Z"))));

    assertOneBookedAndOneVehicleConflict(responses);
    assertThat(fixture.appointmentCount()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "AC-9: the same vehicle booked at two dealerships in parallel, which take different locks:"
          + " the vehicle constraint lets one through, the other gets vehicle-already-booked")
  void parallelRequestsForSameVehicleAtTwoDealershipsGiveOneBooking() throws Exception {
    BookingFixture elsewhere = BookingFixture.create(jdbc);
    try {
      List<HttpResponse<String>> responses =
          sendInParallel(
              List.of(
                  () -> api.postJson(PATH, fixture.bookingJson(TEN)),
                  () ->
                      api.postJson(
                          PATH,
                          fixture.bookingJson(Map.of("dealershipId", elsewhere.dealershipId)))));

      assertOneBookedAndOneVehicleConflict(responses);
      assertThat(fixture.appointmentCount() + elsewhere.appointmentCount()).isEqualTo(1);
    } finally {
      elsewhere.delete();
    }
  }

  @Test
  @DisplayName(
      "AC-18: two identical requests with the same key in parallel: one appointment, one 201 and"
          + " one 200 with the same id, no 409, no 5xx")
  void parallelRequestsWithSameKeyCreateOneAppointment() throws Exception {
    String key = "key-" + UUID.randomUUID();
    String body = fixture.bookingJson(TEN);

    List<HttpResponse<String>> responses =
        sendInParallel(
            List.of(() -> api.postJson(PATH, body, key), () -> api.postJson(PATH, body, key)));

    assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 200);
    assertThat(read(responses.get(0), "$.id")).isEqualTo(read(responses.get(1), "$.id"));
    assertThat(fixture.appointmentCount()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "BR-11: the same key with two different bodies in parallel, both bookable: one 201, one"
          + " 422 idempotency-key-reused, one row")
  void parallelRequestsWithSameKeyAndDifferentBodiesBookOnce() throws Exception {
    String key = "key-" + UUID.randomUUID();

    List<HttpResponse<String>> responses =
        sendInParallel(
            List.of(
                () -> api.postJson(PATH, fixture.bookingJson(TEN), key),
                () -> api.postJson(PATH, fixture.bookingJson("2030-01-07T14:00:00Z"), key)));

    assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 422);
    assertThat(responses)
        .filteredOn(response -> response.statusCode() == 422)
        .allSatisfy(response ->
            assertThat(read(response, "$.type")).isEqualTo("/problems/idempotency-key-reused"));
    assertThat(fixture.appointmentCount()).isEqualTo(1);
  }

  private static void assertAllBookedOnDistinctPairs(List<HttpResponse<String>> responses) {
    assertThat(responses).extracting(HttpResponse::statusCode).containsOnly(201);
    assertThat(responses)
        .extracting(response -> read(response, "$.serviceBayId"))
        .doesNotHaveDuplicates();
    assertThat(responses)
        .extracting(response -> read(response, "$.technicianId"))
        .doesNotHaveDuplicates();
  }

  private static void assertOneBookedAndOneVehicleConflict(List<HttpResponse<String>> responses) {
    assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 409);
    assertThat(responses)
        .filteredOn(response -> response.statusCode() == 409)
        .allSatisfy(response ->
            assertThat(read(response, "$.type")).isEqualTo("/problems/vehicle-already-booked"));
  }

  /** Sends one booking per new vehicle, all for Monday 10:00, released at the same moment. */
  private List<HttpResponse<String>> bookInParallel(int count) throws Exception {
    List<Callable<HttpResponse<String>>> requests = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      String body = fixture.bookingJson(Map.of("vehicleId", fixture.addVehicle()));
      requests.add(() -> api.postJson(PATH, body));
    }
    return sendInParallel(requests);
  }

  /** Runs the requests from one thread each, released at the same moment. */
  private static List<HttpResponse<String>> sendInParallel(
      List<Callable<HttpResponse<String>>> requests) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    try (ExecutorService pool = Executors.newFixedThreadPool(requests.size())) {
      List<Future<HttpResponse<String>>> futures = new ArrayList<>();
      for (Callable<HttpResponse<String>> request : requests) {
        futures.add(
            pool.submit(() -> {
              start.await();
              return request.call();
            }));
      }
      start.countDown();
      List<HttpResponse<String>> responses = new ArrayList<>();
      for (Future<HttpResponse<String>> future : futures) {
        responses.add(future.get(30, TimeUnit.SECONDS));
      }
      return responses;
    }
  }

  private static String read(HttpResponse<String> response, String path) {
    return JsonPath.parse(response.body()).read(path, String.class);
  }
}
