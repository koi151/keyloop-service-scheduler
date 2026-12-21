package com.example.scheduler.appointment.api;

import com.example.scheduler.appointment.application.BookingMetrics;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Puts {@link BookingObservationInterceptor} in front of the booking endpoint only. */
@Configuration(proxyBeanMethods = false)
class BookingObservationConfig implements WebMvcConfigurer {

  private final BookingMetrics metrics;

  BookingObservationConfig(BookingMetrics metrics) {
    this.metrics = metrics;
  }

  @Override
  public void addInterceptors(InterceptorRegistry interceptors) {
    // The exact collection path: GET /{id} is a read, not a booking.
    interceptors
        .addInterceptor(new BookingObservationInterceptor(metrics))
        .addPathPatterns(AppointmentController.BASE_PATH);
  }
}
