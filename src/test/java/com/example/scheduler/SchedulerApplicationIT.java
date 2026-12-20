package com.example.scheduler;

import com.example.scheduler.support.PostgresContainer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(PostgresContainer.class)
class SchedulerApplicationIT {

  @Test
  void contextLoads() {}
}
