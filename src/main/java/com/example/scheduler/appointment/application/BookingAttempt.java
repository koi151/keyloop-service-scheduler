package com.example.scheduler.appointment.application;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentStore;
import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.FreePairFinder;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.ResourcePair;
import com.example.scheduler.appointment.domain.SlotUnavailableException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * One try at booking: choose a free pair and insert the appointment, in one transaction. A separate
 * bean from {@link BookAppointmentService}, so that calls go through the transactional proxy.
 */
@Component
class BookingAttempt {

  private final FreePairFinder freePairs;
  private final AppointmentStore appointments;

  BookingAttempt(FreePairFinder freePairs, AppointmentStore appointments) {
    this.freePairs = freePairs;
    this.appointments = appointments;
  }

  @Transactional
  Appointment tryBook(PlannedBooking booking) {
    BookingRequest request = booking.request();
    ResourcePair pair =
        freePairs
            .findFirstFreePair(request.dealershipId(), request.serviceTypeId(), booking.slot())
            .orElseThrow(() -> SlotUnavailableException.noFreePair(booking.slot()));
    return appointments.insert(booking, pair);
  }
}
