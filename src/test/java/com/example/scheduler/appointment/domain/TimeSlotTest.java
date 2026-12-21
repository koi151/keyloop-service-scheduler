package com.example.scheduler.appointment.domain;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TimeSlotTest {

  private static final Instant TEN = Instant.parse("2030-01-07T10:00:00Z");

  @Test
  @DisplayName("a slot whose end is not after its start cannot exist")
  void rejectsEndNotAfterStart() {
    assertThatIllegalArgumentException().isThrownBy(() -> new TimeSlot(TEN, TEN));
  }
}
