package com.example.scheduler.appointment.infrastructure;

import com.example.scheduler.appointment.domain.DealershipId;
import com.example.scheduler.appointment.domain.DealershipLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The lock as a PostgreSQL transaction-level advisory lock, which the database releases at commit
 * or rollback, also when the application dies.
 */
@Component
class SqlDealershipLock implements DealershipLock {

  /**
   * Advisory locks are named by a 64-bit number, hence the hash. Two dealerships with the same hash
   * would only wait for each other.
   */
  private static final String LOCK =
      "SELECT pg_advisory_xact_lock(hashtextextended(:dealershipId, 0))";

  private final JdbcClient jdbc;

  SqlDealershipLock(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void holdUntilTransactionEnds(DealershipId dealershipId) {
    // The function returns void: there is one row, with nothing to read in it.
    jdbc.sql(LOCK).param("dealershipId", dealershipId.value().toString()).query(row -> {});
  }
}
