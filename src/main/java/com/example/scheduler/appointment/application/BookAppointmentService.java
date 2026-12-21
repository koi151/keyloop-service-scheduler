package com.example.scheduler.appointment.application;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.BookingRules;
import com.example.scheduler.appointment.domain.CustomerId;
import com.example.scheduler.appointment.domain.OpeningHours;
import com.example.scheduler.appointment.domain.OpeningWindow;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.ResourceNotFoundException;
import com.example.scheduler.catalog.DealershipCatalog;
import com.example.scheduler.catalog.DealershipHours;
import com.example.scheduler.catalog.ServiceTypeCatalog;
import com.example.scheduler.customer.CustomerDirectory;
import java.time.Clock;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Books an appointment. Deliberately not transactional: each {@link BookingAttempt} runs in its own
 * transaction, so a later attempt sees a fresh snapshot of the database.
 */
@Service
public class BookAppointmentService {

  private final DealershipCatalog dealerships;
  private final ServiceTypeCatalog serviceTypes;
  private final CustomerDirectory customers;
  private final BookingAttempt attempt;
  private final Clock clock;

  BookAppointmentService(
      DealershipCatalog dealerships,
      ServiceTypeCatalog serviceTypes,
      CustomerDirectory customers,
      BookingAttempt attempt,
      Clock clock) {
    this.dealerships = dealerships;
    this.serviceTypes = serviceTypes;
    this.customers = customers;
    this.attempt = attempt;
    this.clock = clock;
  }

  /** Checks existence, then the booking rules, in the order of spec Section 6.1, then books. */
  public Appointment book(BookingRequest request) {
    var dealership =
        dealerships
            .findHours(request.dealershipId().value())
            .orElseThrow(() -> ResourceNotFoundException.dealership(request.dealershipId()));
    var serviceType =
        serviceTypes
            .findById(request.serviceTypeId().value())
            .orElseThrow(() -> ResourceNotFoundException.serviceType(request.serviceTypeId()));
    if (!customers.customerExists(request.customerId().value())) {
      throw ResourceNotFoundException.customer(request.customerId());
    }
    var vehicle =
        customers
            .findVehicle(request.vehicleId().value())
            .orElseThrow(() -> ResourceNotFoundException.vehicle(request.vehicleId()));
    PlannedBooking booking =
        BookingRules.plan(
            request,
            serviceType.duration(),
            openingHours(dealership),
            new CustomerId(vehicle.ownerId()),
            clock.instant());
    // TODO: retry the next free pair after a lost race, at most 3 attempts (BR-9)
    return attempt.tryBook(booking);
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
