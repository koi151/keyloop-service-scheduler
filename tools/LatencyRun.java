import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Timed run for NFR-2: concurrent clients book appointments against the demo stack and the
 * client-side latency of {@code POST /api/v1/appointments} is reported as percentiles.
 *
 * <p>Every request books its own hour (one oil change per weekday hour, 08:00 to 17:00 in
 * Europe/London, from four weeks after the demo booking), so no two requests compete for a bay,
 * technician or vehicle; as they are all for one dealership, their short transactions still run one
 * after the other, which is the case NFR-2 asks about. Requires a demo database (`docker compose
 * up`). The bookings stay and the default run fills most of the year that can be booked ahead, so
 * recreate the database ({@code docker compose down -v}) before another run. Only 201 answers are
 * timed, and no latency is reported if any answer was not 201.
 *
 * <p>Usage: {@code java tools/LatencyRun.java [baseUrl] [clients] [requests] [warmup]}
 * (defaults: http://localhost:8080 20 2000 200). Not part of the build.
 */
public final class LatencyRun {

  private static final ZoneId LONDON = ZoneId.of("Europe/London");
  /** RFC 3339 with seconds and a numeric offset, as in the API contract's examples. */
  private static final DateTimeFormatter START_AT =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx");
  private static final int WEEKS_AHEAD = 4;
  private static final int FIRST_HOUR = 8;
  private static final int HOURS_PER_DAY = 10;
  private static final String DEALERSHIP = "10000000-0000-0000-0000-000000000001";
  private static final String OIL_CHANGE = "30000000-0000-0000-0000-000000000001";
  /** The demo vehicles with their owners: {vehicle, customer}. */
  private static final String[][] VEHICLES = {
    {"70000000-0000-0000-0000-000000000001", "60000000-0000-0000-0000-000000000001"},
    {"70000000-0000-0000-0000-000000000002", "60000000-0000-0000-0000-000000000001"},
    {"70000000-0000-0000-0000-000000000003", "60000000-0000-0000-0000-000000000002"},
  };

  public static void main(String[] args) throws Exception {
    String baseUrl = args.length > 0 ? args[0] : "http://localhost:8080";
    int clients = args.length > 1 ? Integer.parseInt(args[1]) : 20;
    int requests = args.length > 2 ? Integer.parseInt(args[2]) : 2000;
    int warmup = args.length > 3 ? Integer.parseInt(args[3]) : 200;
    LocalDate firstMonday =
        LocalDate.now(LONDON)
            .with(TemporalAdjusters.next(DayOfWeek.MONDAY))
            .plusWeeks(WEEKS_AHEAD);
    HttpClient client = HttpClient.newHttpClient();
    URI uri = URI.create(baseUrl + "/api/v1/appointments");

    System.out.printf(
        "Warm-up: %d requests; measured: %d requests; %d concurrent clients; slots from %s%n",
        warmup, requests, clients, firstMonday);
    run(client, uri, clients, firstMonday, 0, warmup);
    Result result = run(client, uri, clients, firstMonday, warmup, requests);

    System.out.printf(
        "Wall time %.1f s, %.0f requests/s; non-201 answers: %d%n",
        result.wallNanos() / 1e9, requests / (result.wallNanos() / 1e9), result.failures());
    if (result.failures() > 0) {
      System.out.println("Not every answer was 201: no latency reported. Recreate the database first.");
      System.exit(1);
    }
    List<Long> micros = result.micros();
    Collections.sort(micros);
    System.out.printf(
        "Latency ms: p50 %.1f  p90 %.1f  p95 %.1f  p99 %.1f  max %.1f%n",
        percentile(micros, 50), percentile(micros, 90), percentile(micros, 95),
        percentile(micros, 99), micros.getLast() / 1000.0);
  }

  private record Result(List<Long> micros, int failures, long wallNanos) {}

  /** Sends requests {@code first .. first + count - 1} from {@code clients} threads. */
  private static Result run(
      HttpClient client, URI uri, int clients, LocalDate firstMonday, int first, int count)
      throws Exception {
    AtomicInteger next = new AtomicInteger(first);
    AtomicInteger failures = new AtomicInteger();
    List<Long> micros = Collections.synchronizedList(new ArrayList<>());
    long start = System.nanoTime();
    try (ExecutorService pool = Executors.newFixedThreadPool(clients)) {
      List<Future<?>> workers = new ArrayList<>();
      for (int c = 0; c < clients; c++) {
        workers.add(
            pool.submit(() -> {
              for (int i = next.getAndIncrement(); i < first + count; i = next.getAndIncrement()) {
                HttpRequest request =
                    HttpRequest.newBuilder(uri)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body(firstMonday, i)))
                        .build();
                long sent = System.nanoTime();
                HttpResponse<String> response =
                    client.send(request, HttpResponse.BodyHandlers.ofString());
                long elapsed = (System.nanoTime() - sent) / 1000;
                if (response.statusCode() == 201) {
                  micros.add(elapsed);
                } else {
                  failures.incrementAndGet();
                }
              }
              return null;
            }));
      }
      for (Future<?> worker : workers) {
        worker.get();
      }
    }
    return new Result(new ArrayList<>(micros), failures.get(), System.nanoTime() - start);
  }

  /** Request {@code index} books weekday hour {@code index}, counting from the first Monday. */
  private static String body(LocalDate firstMonday, int index) {
    int day = index / HOURS_PER_DAY;
    LocalDate date = firstMonday.plusWeeks(day / 5).plusDays(day % 5);
    ZonedDateTime start =
        ZonedDateTime.of(date, LocalTime.of(FIRST_HOUR + index % HOURS_PER_DAY, 0), LONDON);
    String[] vehicle = VEHICLES[index % VEHICLES.length];
    return """
        {"customerId":"%s","vehicleId":"%s","serviceTypeId":"%s","dealershipId":"%s","startAt":"%s"}
        """
        .formatted(vehicle[1], vehicle[0], OIL_CHANGE, DEALERSHIP, START_AT.format(start));
  }

  private static double percentile(List<Long> sorted, int percent) {
    int rank = (int) Math.ceil(percent / 100.0 * sorted.size()) - 1;
    return sorted.get(Math.max(rank, 0)) / 1000.0;
  }
}
