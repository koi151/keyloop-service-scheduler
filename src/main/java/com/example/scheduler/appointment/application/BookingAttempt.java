package com.example.scheduler.appointment.application;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentStore;
import com.example.scheduler.appointment.domain.BookingRequest;
import com.example.scheduler.appointment.domain.DealershipLock;
import com.example.scheduler.appointment.domain.FreePairFinder;
import com.example.scheduler.appointment.domain.PlannedBooking;
import com.example.scheduler.appointment.domain.ResourcePair;
import com.example.scheduler.appointment.domain.SlotUnavailableException;
import com.example.scheduler.appointment.domain.TimeSlot;
import com.example.scheduler.appointment.domain.VehicleAlreadyBookedException;
import com.example.scheduler.appointment.domain.VehicleId;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * One try at booking: take the dealership's turn, check the vehicle, choose a free pair and insert
 * the appointment, in one transaction. A separate bean from {@link BookAppointmentService}, so that
 * calls go through the transactional proxy.
 */
@Component
class BookingAttempt {

  private final DealershipLock dealershipLock;
  private final FreePairFinder freePairs;
  private final AppointmentStore appointments;

  BookingAttempt(
      DealershipLock dealershipLock, FreePairFinder freePairs, AppointmentStore appointments) {
    this.dealershipLock = dealershipLock;
    this.freePairs = freePairs;
    this.appointments = appointments;
  }

  @Transactional
  Appointment tryBook(PlannedBooking booking) {
    BookingRequest request = booking.request();
    // First, and as a statement of its own: under READ COMMITTED each later query then sees
    // everything the previous holder of the lock committed.
    dealershipLock.holdUntilTransactionEnds(request.dealershipId());
    checkVehicleIsFree(request.vehicleId(), booking.slot());
    ResourcePair pair =
        freePairs
            .findFirstFreePair(request.dealershipId(), request.serviceTypeId(), booking.slot())
            .orElseThrow(() -> SlotUnavailableException.noFreePair(booking.slot()));
    return appointments.insert(booking, pair);
  }

  /** BR-7; before the pair, so that a vehicle conflict wins over a full slot (spec Section 6.1). */
  private void checkVehicleIsFree(VehicleId vehicleId, TimeSlot slot) {
    if (appointments.vehicleIsBooked(vehicleId, slot)) {
      throw VehicleAlreadyBookedException.overlapping(vehicleId, slot);
    }
  }
}
