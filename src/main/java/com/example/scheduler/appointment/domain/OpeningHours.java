package com.example.scheduler.appointment.domain;

import java.time.DayOfWeek;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

/**
 * A dealership's weekly opening hours, in local time of its IANA zone (BR-3, A6). A weekday without
 * a window is closed.
 */
public record OpeningHours(ZoneId zone, Map<DayOfWeek, OpeningWindow> windows) {

  public OpeningHours {
    windows = Map.copyOf(windows);
  }

  /**
   * Whether the whole slot lies inside one window: start and end on the same local date, the start
   * no earlier than opening and the end no later than closing. Each instant is converted with the
   * offset in force on that date, so a daylight-saving change is respected.
   */
  public boolean contains(TimeSlot slot) {
    ZonedDateTime start = slot.start().atZone(zone);
    ZonedDateTime end = slot.end().atZone(zone);
    OpeningWindow window = windows.get(start.getDayOfWeek());
    return window != null
        && start.toLocalDate().equals(end.toLocalDate())
        && !start.toLocalTime().isBefore(window.opensAt())
        && !end.toLocalTime().isAfter(window.closesAt());
  }
}
