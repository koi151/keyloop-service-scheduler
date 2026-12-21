package com.example.scheduler.appointment.application;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentStore;
import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.BookingRules;
import com.example.scheduler.appointment.domain.CustomerId;
import com.example.scheduler.appointment.domain.DealershipId;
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
import java.time.Clock;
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
   * Checks existence, the booking rules and the vehicle, in the order of spec Section 6.1, then
   * books.
   */
  public Appointment book(BookingRequest request) {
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
    checkVehicleIsFree(booking);
    return reserveWithinAttempts(booking);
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
  // TODO: answer IdempotencyKeyConflictException and every 409 of a keyed request by looking the
  //  key up again (system-design.md Section 6.5, slice S6)
  private Appointment reserveWithinAttempts(PlannedBooking booking) {
    for (int attemptNumber = 1; attemptNumber <= MAX_ATTEMPTS; attemptNumber++) {
      try {
        return attempt.tryBook(booking);
      } catch (SlotTakenException lostRace) {
        LOG.info(
            "booking.slot_taken bay={} technician={} reason={} attempt={}",
            lostRace.pair().bayId().value(),
            lostRace.pair().technicianId().value(),
            lostRace.reason(),
            attemptNumber);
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
