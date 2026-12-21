package com.example.scheduler.appointment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentStore;
import com.example.scheduler.appointment.domain.BayId;
import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.CustomerId;
import com.example.scheduler.appointment.domain.DealershipId;
import com.example.scheduler.appointment.domain.IdempotencyKey;
import com.example.scheduler.appointment.domain.IdempotencyKeyConflictException;
import com.example.scheduler.appointment.domain.IdempotencyKeyReusedException;
import com.example.scheduler.appointment.domain.KeyedAppointment;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.RequestFingerprint;
import com.example.scheduler.appointment.domain.ResourcePair;
import com.example.scheduler.appointment.domain.ServiceTypeId;
import com.example.scheduler.appointment.domain.SlotTakenException;
import com.example.scheduler.appointment.domain.SlotUnavailableException;
import com.example.scheduler.appointment.domain.TechnicianId;
import com.example.scheduler.appointment.domain.TimeSlot;
import com.example.scheduler.appointment.domain.VehicleAlreadyBookedException;
import com.example.scheduler.appointment.domain.VehicleId;
import com.example.scheduler.catalog.DealershipCatalog;
import com.example.scheduler.catalog.DealershipHours;
import com.example.scheduler.catalog.ServiceTypeCatalog;
import com.example.scheduler.catalog.ServiceTypeSummary;
import com.example.scheduler.customer.CustomerDirectory;
import com.example.scheduler.customer.VehicleSummary;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The retry loop around {@link BookingAttempt}, and the second idempotency look-up before a 409,
 * with the attempt and the store replaced by test doubles: a lost race, or a twin request
 * committing between the two look-ups, cannot be produced on demand against a real database (spec
 * AC-8, system-design.md Section 6.5). The parallel HTTP tests cover the same paths without control
 * over timing.
 */
class BookAppointmentServiceTest {

  private static final Instant MONDAY_TEN = Instant.parse("2030-01-07T10:00:00Z");
  private static final IdempotencyKey KEY = new IdempotencyKey("key-1");

  private final BookingAttempt attempt = mock(BookingAttempt.class);
  private final AppointmentStore appointments = mock(AppointmentStore.class);
  private final BookingProgress progress = new BookingProgress();
  private final BookingRequest request =
      new BookingRequest(
          new CustomerId(UUID.randomUUID()),
          new VehicleId(UUID.randomUUID()),
          new ServiceTypeId(UUID.randomUUID()),
          new DealershipId(UUID.randomUUID()),
          MONDAY_TEN);
  private BookAppointmentService service;

  @BeforeEach
  void setUp() {
    DealershipCatalog dealerships = mock(DealershipCatalog.class);
    when(dealerships.findHours(request.dealershipId().value()))
        .thenReturn(
            Optional.of(
                new DealershipHours(
                    request.dealershipId().value(),
                    ZoneId.of("Europe/London"),
                    List.of(
                        new DealershipHours.Day(
                            DayOfWeek.MONDAY, LocalTime.of(8, 0), LocalTime.of(18, 0))))));
    ServiceTypeCatalog serviceTypes = mock(ServiceTypeCatalog.class);
    when(serviceTypes.findById(request.serviceTypeId().value()))
        .thenReturn(
            Optional.of(
                new ServiceTypeSummary(request.serviceTypeId().value(), Duration.ofMinutes(60))));
    CustomerDirectory customers = mock(CustomerDirectory.class);
    when(customers.customerExists(request.customerId().value())).thenReturn(true);
    when(customers.findVehicle(request.vehicleId().value()))
        .thenReturn(
            Optional.of(
                new VehicleSummary(request.vehicleId().value(), request.customerId().value())));
    service =
        new BookAppointmentService(
            dealerships,
            serviceTypes,
            customers,
            appointments,
            attempt,
            Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC));
  }

  @Test
  @DisplayName("BR-9: after a lost race the next attempt books, and its appointment is returned")
  void booksOnNextAttemptAfterLostRace() {
    Appointment booked = mock(Appointment.class);
    when(attempt.tryBook(any(PlannedBooking.class))).thenThrow(lostRace()).thenReturn(booked);

    assertThat(service.book(request, Optional.empty(), progress).appointment()).isSameAs(booked);
    verify(attempt, times(2)).tryBook(any(PlannedBooking.class));
    assertThat(progress.attempts()).isEqualTo(2);
    assertThat(progress.lostRaces()).containsExactly("appointment_no_bay_overlap");
    assertThat(progress.outcome()).contains(BookingOutcome.CREATED);
  }

  @Test
  @DisplayName("AC-8: every attempt loses its race; after 3 attempts the slot is unavailable")
  void givesUpAfterThreeLostRaces() {
    when(attempt.tryBook(any(PlannedBooking.class))).thenThrow(lostRace());

    assertThatThrownBy(() -> service.book(request, Optional.empty(), progress))
        .isInstanceOf(SlotUnavailableException.class)
        .hasMessageContaining("booked by other requests");
    verify(attempt, times(3)).tryBook(any(PlannedBooking.class));
    assertThat(progress.attempts()).isEqualTo(3);
    assertThat(progress.outcome()).contains(BookingOutcome.SLOT_UNAVAILABLE);
    assertThat(progress.problemType()).contains("slot-unavailable");
  }

  @Test
  @DisplayName("No free pair ends the request at once: there is no race to retry")
  void doesNotRetryWhenNoPairIsFree() {
    when(attempt.tryBook(any(PlannedBooking.class)))
        .thenThrow(
            SlotUnavailableException.noFreePair(
                TimeSlot.starting(MONDAY_TEN, Duration.ofMinutes(60))));

    assertThatThrownBy(() -> service.book(request, Optional.empty(), progress))
        .isInstanceOf(SlotUnavailableException.class)
        .hasMessageStartingWith("No service bay");
    verify(attempt, times(1)).tryBook(any(PlannedBooking.class));
  }

  @Test
  @DisplayName(
      "AC-9: a vehicle conflict at insert ends the request at once: another pair cannot fix it")
  void doesNotRetryWhenVehicleIsAlreadyBooked() {
    when(attempt.tryBook(any(PlannedBooking.class)))
        .thenThrow(
            VehicleAlreadyBookedException.onInsert(
                request.vehicleId(), TimeSlot.starting(MONDAY_TEN, Duration.ofMinutes(60)), null));

    assertThatThrownBy(() -> service.book(request, Optional.empty(), progress))
        .isInstanceOf(VehicleAlreadyBookedException.class);
    verify(attempt, times(1)).tryBook(any(PlannedBooking.class));
  }

  @Test
  @DisplayName(
      "BR-11: a twin with the same key booked the vehicle after the first look-up; the 409 is"
          + " replaced by its appointment")
  void replaysInsteadOfVehicleConflictForSameKey() {
    Appointment twin = mock(Appointment.class);
    when(appointments.findByKey(KEY))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(new KeyedAppointment(twin, RequestFingerprint.of(request))));
    when(appointments.vehicleIsBooked(any(VehicleId.class), any(TimeSlot.class))).thenReturn(true);

    BookingResult result = service.book(request, Optional.of(KEY), progress);

    assertThat(result).isEqualTo(new BookingResult.Replayed(twin));
    verify(attempt, never()).tryBook(any(PlannedBooking.class));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("attemptConflicts")
  @DisplayName(
      "BR-11: an attempt ending in a conflict re-reads the key and returns the twin's"
          + " appointment")
  void replaysInsteadOfAttemptConflictForSameKey(RuntimeException conflict) {
    Appointment twin = mock(Appointment.class);
    when(appointments.findByKey(KEY))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(new KeyedAppointment(twin, RequestFingerprint.of(request))));
    when(attempt.tryBook(any(PlannedBooking.class))).thenThrow(conflict);

    assertThat(service.book(request, Optional.of(KEY), progress))
        .isEqualTo(new BookingResult.Replayed(twin));
  }

  @Test
  @DisplayName(
      "BR-11: a request with a different body stored the key after the first look-up; the 409"
          + " becomes idempotency-key-reused, never someone else's appointment")
  void rejectsReusedKeyFoundAfterConflict() {
    when(appointments.findByKey(KEY))
        .thenReturn(Optional.empty())
        .thenReturn(
            Optional.of(
                new KeyedAppointment(
                    mock(Appointment.class), new RequestFingerprint("other-request"))));
    when(appointments.vehicleIsBooked(any(VehicleId.class), any(TimeSlot.class))).thenReturn(true);

    assertThatThrownBy(() -> service.book(request, Optional.of(KEY), progress))
        .isInstanceOf(IdempotencyKeyReusedException.class);
  }

  static Stream<RuntimeException> attemptConflicts() {
    TimeSlot slot = TimeSlot.starting(MONDAY_TEN, Duration.ofMinutes(60));
    return Stream.of(
        SlotUnavailableException.noFreePair(slot),
        VehicleAlreadyBookedException.onInsert(new VehicleId(UUID.randomUUID()), slot, null),
        new IdempotencyKeyConflictException(null));
  }

  private static SlotTakenException lostRace() {
    ResourcePair pair =
        new ResourcePair(new BayId(UUID.randomUUID()), new TechnicianId(UUID.randomUUID()));
    return new SlotTakenException(pair, "appointment_no_bay_overlap", null);
  }
}
