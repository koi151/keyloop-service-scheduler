package com.example.scheduler.appointment.domain;

import java.time.LocalTime;

/** The local times between which a dealership is open on one weekday. */
public record OpeningWindow(LocalTime opensAt, LocalTime closesAt) {

  public OpeningWindow {
    if (!opensAt.isBefore(closesAt)) {
      throw new IllegalArgumentException("opens at " + opensAt + ", not before " + closesAt);
    }
  }
}
