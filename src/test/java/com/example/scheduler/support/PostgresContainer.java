package com.example.scheduler.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * PostgreSQL for integration tests, wired in through {@code @ServiceConnection}. Spring caches a
 * test context with its beans, so every test class with the same configuration shares one
 * container; a class with another configuration (such as the {@code demo} profile) gets its own,
 * which keeps the demo seed out of the other tests.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresContainer {

  @Bean
  @ServiceConnection
  PostgreSQLContainer postgres() {
    return new PostgreSQLContainer("postgres:16");
  }
}
