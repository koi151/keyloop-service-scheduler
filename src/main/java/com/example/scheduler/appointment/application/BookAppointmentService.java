package com.example.scheduler.appointment.application;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentStore;
import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.BookingRules;
import com.example.scheduler.appointment.domain.CustomerId;
import com.example.scheduler.appointment.domain.DealershipId;
import com.example.scheduler.appointment.domain.IdempotencyKey;
import com.example.scheduler.appointment.domain.IdempotencyKeyConflictException;
import com.example.scheduler.appointment.domain.IdempotencyKeyReusedException;
import com.example.scheduler.appointment.domain.KeyedRequest;
import com.example.scheduler.appointment.domain.OpeningHours;
import com.example.scheduler.appointment.domain.OpeningWindow;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.ResourceNotFoundException;
import com.example.scheduler.appointment.domain.ServiceTypeId;
import com.example.scheduler.appointment.domain.SlotTakenException;
import com.example.scheduler.appointment.domain.SlotUnavailableException;
import com.example.scheduler.appointment.domain.VehicleAlreadyBookedException;
import com.example.scheduler.appointment.domain.VehicleId;
import com.example.scheduler.catalog.DealershipCatalog;
import com.example.scheduler.catalog.DealershipHours;
import com.example.scheduler.catalog.ServiceTypeCatalog;
import com.example.scheduler.catalog.ServiceTypeSummary;
import com.example.scheduler.customer.CustomerDirectory;
import com.example.scheduler.shared.ProblemException;
import java.time.Clock;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Books an appointment. Deliberately not transactional: each {@link BookingAttempt} runs in its own
 * transaction, so a later attempt sees a fresh snapshot of the database.
 */
@Service
public class BookAppointmentService {

  /** BR-9: attempts per request before the slot is reported unavailable. */
  static final int MAX_ATTEMPTS = 3;

  private static final Logger LOG = LoggerFactory.getLogger(BookAppointmentService.class);

  private final DealershipCatalog dealerships;
  private final ServiceTypeCatalog serviceTypes;
  private final CustomerDirectory customers;
  private final AppointmentStore appointments;
  private final BookingAttempt attempt;
  private final Clock clock;

  BookAppointmentService(
      DealershipCatalog dealerships,
      ServiceTypeCatalog serviceTypes,
      CustomerDirectory customers,
      AppointmentStore appointments,
      BookingAttempt attempt,
      Clock clock) {
    this.dealerships = dealerships;
    this.serviceTypes = serviceTypes;
    this.customers = customers;
    this.appointments = appointments;
    this.attempt = attempt;
    this.clock = clock;
  }

  /**
   * Books the request, in the order of checks of spec Section 6.1. With an idempotency key, an
   * appointment already booked under it is returned instead (BR-11): looked up first, and again
   * before any 409, since a concurrent twin may have just taken the slot or the vehicle
   * (system-design.md Section 6.5). Attempts, lost races and the outcome go into {@code progress}
   * for the request's summary log line and metrics (Section 8).
   */
  public BookingResult book(
      BookingRequest request, Optional<IdempotencyKey> key, BookingProgress progress) {
    try {
      BookingResult result = bookOrReplay(request, key, progress);
      progress.succeeded(result);
      return result;
    } catch (ProblemException problem) {
      progress.failed(problem);
      throw problem;
    }
  }

  private BookingResult bookOrReplay(
      BookingRequest request, Optional<IdempotencyKey> key, BookingProgress progress) {
    Optional<KeyedRequest> keyed = key.map(present -> KeyedRequest.of(present, request));
    Optional<Appointment> earlier = keyed.flatMap(this::bookedUnderKey);
    if (earlier.isPresent()) {
      return new BookingResult.Replayed(earlier.get());
    }
    try {
      return new BookingResult.Created(bookNew(request, key, progress));
    } catch (VehicleAlreadyBookedException
        | SlotUnavailableException
        | IdempotencyKeyConflictException conflict) {
      return new BookingResult.Replayed(
          keyed.flatMap(this::bookedUnderKey).orElseThrow(() -> conflict));
    }
  }

  /**
   * The appointment booked under the request's key, if the same request booked it; 422 if a
   * different request did.
   */
  private Optional<Appointment> bookedUnderKey(KeyedRequest keyed) {
    return appointments
        .findByKey(keyed.key())
        .map(stored -> {
          if (!stored.fingerprint().equals(keyed.fingerprint())) {
            throw new IdempotencyKeyReusedException();
          }
          return stored.appointment();
        });
  }

  /** Checks existence, the booking rules and the vehicle, then reserves a bay and technician. */
  private Appointment bookNew(
      BookingRequest request, Optional<IdempotencyKey> key, BookingProgress progress) {
    DealershipHours dealership = findDealership(request.dealershipId());
    ServiceTypeSummary serviceType = findServiceType(request.serviceTypeId());
    checkCustomerExists(request.customerId());
    CustomerId vehicleOwner = findVehicleOwner(request.vehicleId());
    PlannedBooking booking =
        BookingRules.plan(
            request,
            serviceType.duration(),
            openingHours(dealership),
            vehicleOwner,
            clock.instant());
    PlannedBooking toStore = key.map(booking::withKey).orElse(booking);
    checkVehicleIsFree(toStore);
    return reserveWithinAttempts(toStore, progress);
  }

  /** BR-7, before any attempt. */
  private void checkVehicleIsFree(PlannedBooking booking) {
    VehicleId vehicleId = booking.request().vehicleId();
    if (appointments.vehicleIsBooked(vehicleId, booking.slot())) {
      throw VehicleAlreadyBookedException.overlapping(vehicleId, booking.slot());
    }
  }

  /**
   * Tries up to {@link #MAX_ATTEMPTS} times, each in a new transaction that sees the bookings that
   * won the earlier races. Only a lost race is retried; any other outcome ends the loop.
   */
  private Appointment reserveWithinAttempts(PlannedBooking booking, BookingProgress progress) {
    for (int attemptNumber = 1; attemptNumber <= MAX_ATTEMPTS; attemptNumber++) {
      progress.attemptStarted();
      try {
        return attempt.tryBook(booking);
      } catch (SlotTakenException lostRace) {
        LOG.info(
            "booking.slot_taken bay={} technician={} reason={} attempt={}",
            lostRace.pair().bayId().value(),
            lostRace.pair().technicianId().value(),
            lostRace.reason(),
            attemptNumber);
        progress.slotTaken(lostRace.reason());
      }
    }
    throw SlotUnavailableException.afterLostRaces(booking.slot());
  }

  private DealershipHours findDealership(DealershipId id) {
    return dealerships
        .findHours(id.value())
        .orElseThrow(() -> ResourceNotFoundException.dealership(id));
  }

  private ServiceTypeSummary findServiceType(ServiceTypeId id) {
    return serviceTypes
        .findById(id.value())
        .orElseThrow(() -> ResourceNotFoundException.serviceType(id));
  }

  private void checkCustomerExists(CustomerId id) {
    if (!customers.customerExists(id.value())) {
      throw ResourceNotFoundException.customer(id);
    }
  }

  private CustomerId findVehicleOwner(VehicleId id) {
    return customers
        .findVehicle(id.value())
        .map(vehicle -> new CustomerId(vehicle.ownerId()))
        .orElseThrow(() -> ResourceNotFoundException.vehicle(id));
  }

  private static OpeningHours openingHours(DealershipHours dealership) {
    return new OpeningHours(
        dealership.timeZone(),
        dealership.days().stream()
            .collect(
                Collectors.toMap(
                    DealershipHours.Day::dayOfWeek,
                    day -> new OpeningWindow(day.opensAt(), day.closesAt()))));
  }
}
