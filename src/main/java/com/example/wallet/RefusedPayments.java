package com.example.wallet;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * Counts refused payments by reason. Spring asks it before {@link ApiExceptionHandler}, when the
 * database transaction has already ended. It only counts, and leaves the answer to the next one.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RefusedPayments implements HandlerExceptionResolver {

	private final MeterRegistry metrics;

	RefusedPayments(MeterRegistry metrics) {
		this.metrics = metrics;
	}

	@Override
	public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
			Exception ex) {
		if (isPayment(request) && isRefusal(ex)) {
			Counter.builder("wallet.payments.refused")
				.description("Payments that the wallet refused")
				.tag("reason", ex.getClass().getSimpleName().replace("Exception", ""))
				.register(this.metrics)
				.increment();
		}
		return null;
	}

	/** Every request that moves money has this header, and no other request needs it. */
	private static boolean isPayment(HttpServletRequest request) {
		return request.getHeader("Idempotency-Key") != null;
	}

	/** The exceptions of this application are its own rules. Any other one is bad input or a bug. */
	private static boolean isRefusal(Exception ex) {
		return ex.getClass().getPackageName().startsWith(RefusedPayments.class.getPackageName());
	}

}
