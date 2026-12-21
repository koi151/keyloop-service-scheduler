package com.example.scheduler.appointment.application;

import com.example.scheduler.appointment.domain.Appointment;
import com.example.scheduler.appointment.domain.AppointmentId;
import com.example.scheduler.appointment.domain.AppointmentStore;
import com.example.scheduler.appointment.domain.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GetAppointmentService {

  private final AppointmentStore appointments;

  GetAppointmentService(AppointmentStore appointments) {
    this.appointments = appointments;
  }

  /** Returns the appointment with this id, or throws {@link ResourceNotFoundException}. */
  @Transactional(readOnly = true)
  public Appointment get(AppointmentId id) {
    return appointments.findById(id).orElseThrow(() -> ResourceNotFoundException.appointment(id));
  }
}
