package com.example.scheduler.appointment.application;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.catalog.ServiceTypeCatalog;
import org.springframework.stereotype.Service;

/**
 * Books an appointment. Deliberately not transactional: each {@link BookingAttempt} runs in its own
 * transaction, so a later attempt sees a fresh snapshot of the database.
 */
@Service
public class BookAppointmentService {

  private final ServiceTypeCatalog serviceTypes;
  private final BookingAttempt attempt;

  BookAppointmentService(ServiceTypeCatalog serviceTypes, BookingAttempt attempt) {
    this.serviceTypes = serviceTypes;
    this.attempt = attempt;
  }

  public Appointment book(BookingRequest request) {
    var serviceType =
        serviceTypes
            .findById(request.serviceTypeId().value())
            .orElseThrow(() ->
                new UnsupportedOperationException(
                    "TODO: existence checks in spec order, 404 not-found"));
    // TODO: retry the next free pair after a lost race, at most 3 attempts (BR-9)
    return attempt.tryBook(PlannedBooking.of(request, serviceType.duration()));
  }
}
