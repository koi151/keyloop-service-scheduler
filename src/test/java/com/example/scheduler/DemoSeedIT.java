package com.example.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.support.PostgresContainer;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("demo")
@Import(PostgresContainer.class)
class DemoSeedIT {

  private static final ZoneId LONDON = ZoneId.of("Europe/London");

  @Autowired JdbcTemplate jdbc;

  @Test
  @DisplayName("NFR-5: the demo seed books next Monday 09:00-10:30 London time, in the future")
  void seedsDemoAppointmentOnNextMondayMorning() {
    OffsetDateTime[] interval =
        jdbc.queryForObject(
            "SELECT start_at, end_at FROM appointment WHERE id = '80000000-0000-0000-0000-000000000001'",
            (rs, row) ->
                new OffsetDateTime[] {
                  rs.getObject("start_at", OffsetDateTime.class),
                  rs.getObject("end_at", OffsetDateTime.class)
                });

    ZonedDateTime localStart = interval[0].atZoneSameInstant(LONDON);
    assertThat(localStart.getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
    assertThat(localStart.toLocalTime()).isEqualTo(LocalTime.of(9, 0));
    assertThat(interval[0].toInstant())
        .isAfter(Instant.now())
        .isBefore(Instant.now().plus(Duration.ofDays(8)));
    assertThat(Duration.between(interval[0], interval[1])).isEqualTo(Duration.ofMinutes(90));
  }
}
