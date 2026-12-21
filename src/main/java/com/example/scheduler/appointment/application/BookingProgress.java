package com.example.scheduler.appointment.application;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.shared.ProblemException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * What happened while one booking request was served, for its summary log line and metrics
 * (system-design.md Section 8). One instance per request; not shared between threads.
 */
public final class BookingProgress {

  private int attempts;
  private final List<String> lostRaces = new ArrayList<>();
  private @Nullable BookingOutcome outcome;
  private @Nullable Appointment appointment;
  private @Nullable String problemType;

  void attemptStarted() {
    attempts++;
  }

  /** An attempt lost a race; {@code reason} is the constraint name, or {@code deadlock}. */
  void slotTaken(String reason) {
    lostRaces.add(reason);
  }

  void succeeded(BookingResult result) {
    outcome =
        switch (result) {
          case BookingResult.Created _ -> BookingOutcome.CREATED;
          case BookingResult.Replayed _ -> BookingOutcome.REPLAYED;
        };
    appointment = result.appointment();
  }

  void failed(ProblemException problem) {
    outcome = BookingOutcome.of(problem).orElse(null);
    problemType = problem.type().name();
  }

  /** Attempts to reserve a bay and technician; 0 if the request ended before the first. */
  public int attempts() {
    return attempts;
  }

  /** The reason of each lost race, in order. */
  public List<String> lostRaces() {
    return List.copyOf(lostRaces);
  }

  /** Empty if the request never reached the booking service, or failed in an unexpected way. */
  public Optional<BookingOutcome> outcome() {
    return Optional.ofNullable(outcome);
  }

  /** The appointment booked or replayed, if any. */
  public Optional<Appointment> appointment() {
    return Optional.ofNullable(appointment);
  }

  /** The problem type name of a failed booking, e.g. {@code slot-unavailable}. */
  public Optional<String> problemType() {
    return Optional.ofNullable(problemType);
  }
}
