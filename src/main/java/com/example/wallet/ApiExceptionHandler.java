package com.example.wallet;

import com.example.wallet.account.AccountNotFoundException;
import com.example.wallet.account.RecipientNotFoundException;
import com.example.wallet.account.TooManyAccountsException;
import com.example.wallet.cashout.CodeNotAcceptedException;
import com.example.wallet.ledger.AlreadyReversedException;
import com.example.wallet.ledger.CashInNotFoundException;
import com.example.wallet.ledger.DailyLimitExceededException;
import com.example.wallet.ledger.IdempotencyKeyReusedException;
import com.example.wallet.ledger.InsufficientFundsException;
import com.example.wallet.ledger.ReversalTooLateException;
import com.example.wallet.ledger.SameAccountTransferException;
import com.example.wallet.moneyrequest.MoneyRequestNotFoundException;
import com.example.wallet.moneyrequest.RequestClosedException;
import com.example.wallet.moneyrequest.SelfRequestException;
import com.example.wallet.ratelimit.RateLimitedException;
import com.example.wallet.user.InvalidLoginException;
import com.example.wallet.user.LoginEndedException;
import com.example.wallet.user.MobileNumberTakenException;
import com.example.wallet.user.WeakPasswordException;
import com.example.wallet.user.WrongPasswordException;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.MDC;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns business errors into RFC 9457 problem responses. The base class handles bad input. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	@ExceptionHandler
	ProblemDetail handle(AccountNotFoundException ex) {
		return problem(HttpStatus.NOT_FOUND, "Account not found", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(RecipientNotFoundException ex) {
		return problem(HttpStatus.NOT_FOUND, "Recipient not found", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(TooManyAccountsException ex) {
		return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Too many accounts", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(CashInNotFoundException ex) {
		return problem(HttpStatus.NOT_FOUND, "Cash-in not found", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(AlreadyReversedException ex) {
		return problem(HttpStatus.CONFLICT, "Already reversed", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(ReversalTooLateException ex) {
		return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Too late to reverse", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(CodeNotAcceptedException ex) {
		return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Code not accepted", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(SameAccountTransferException ex) {
		return problem(HttpStatus.BAD_REQUEST, "Same account", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(MoneyRequestNotFoundException ex) {
		return problem(HttpStatus.NOT_FOUND, "Money request not found", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(RequestClosedException ex) {
		return problem(HttpStatus.CONFLICT, "Request closed", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(SelfRequestException ex) {
		return problem(HttpStatus.BAD_REQUEST, "Same person", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(InsufficientFundsException ex) {
		return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Insufficient funds", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(DailyLimitExceededException ex) {
		return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Daily limit reached", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(IdempotencyKeyReusedException ex) {
		return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency key reused", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(MobileNumberTakenException ex) {
		return problem(HttpStatus.CONFLICT, "Mobile number taken", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(InvalidLoginException ex) {
		return problem(HttpStatus.UNAUTHORIZED, "Login failed", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(LoginEndedException ex) {
		return problem(HttpStatus.UNAUTHORIZED, "Login ended", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(WeakPasswordException ex) {
		return problem(HttpStatus.BAD_REQUEST, "Weak password", ex);
	}

	@ExceptionHandler
	ProblemDetail handle(WrongPasswordException ex) {
		return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Wrong password", ex);
	}

	@ExceptionHandler
	ResponseEntity<ProblemDetail> handle(RateLimitedException ex) {
		return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
			.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, ex.getRetryAfter().toSeconds())))
			.body(problem(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts", ex));
	}

	/**
	 * The firewall of Spring Security checks headers and parameters only when something reads
	 * them, so this can also happen in a controller. Its own message would repeat the value.
	 */
	@ExceptionHandler
	ProblemDetail handle(RequestRejectedException ex) {
		return malformed("A header or parameter contains characters that are not allowed");
	}

	/** Tomcat throws this for a parameter that it can't decode, such as "%zz". */
	@ExceptionHandler
	ProblemDetail handle(InvalidParameterException ex) {
		return malformed("The parameters of this request can't be decoded");
	}

	/**
	 * Another transaction held a lock for too long. Never a 4xx: the web page would take that for a
	 * final refusal, and would not retry with the same key.
	 */
	@ExceptionHandler
	ProblemDetail handle(PessimisticLockingFailureException ex) {
		this.logger.warn("Gave up waiting for a database lock", ex);
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
				"The server is busy. Try again, with the same idempotency key if you sent one");
		problem.setTitle("Busy");
		return problem;
	}

	/** Says nothing about the cause, because it could contain private details. The id leads to it in the log. */
	@ExceptionHandler
	ProblemDetail handle(Exception ex) {
		this.logger.error("Request failed unexpectedly", ex);
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
				"The server could not finish this request. Mention %s when you report it"
					.formatted(MDC.get(RequestIdFilter.MDC_KEY)));
		problem.setTitle("Unexpected error");
		return problem;
	}

	private static ProblemDetail malformed(String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
		problem.setTitle("Malformed request");
		return problem;
	}

	private static ProblemDetail problem(HttpStatus status, String title, RuntimeException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
		problem.setTitle(title);
		return problem;
	}

}
