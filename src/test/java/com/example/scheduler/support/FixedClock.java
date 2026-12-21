package com.example.scheduler.support;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Fixes "now" for integration tests at {@link #NOW}, so bookings in January 2030 stay in the future
 * whatever the real date. Every test class on the shared configuration imports it together with
 * {@link PostgresContainer}, so they keep sharing one Spring context.
 */
@TestConfiguration(proxyBeanMethods = false)
public class FixedClock {

  public static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");

  @Bean
  @Primary
  Clock fixedClock() {
    return Clock.fixed(NOW, ZoneOffset.UTC);
  }
}
