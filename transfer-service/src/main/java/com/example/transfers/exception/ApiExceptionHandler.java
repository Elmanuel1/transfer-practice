package com.example.transfers.exception;

import com.example.ledgerclient.exception.LedgerUnavailableException;
import java.util.List;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@Slf4j
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(TooManyDecimalsException.class)
    ProblemDetail badRequest(TooManyDecimalsException exception) {
        return problem(HttpStatus.BAD_REQUEST, exception);
    }

    @ExceptionHandler({AccountNotFoundException.class, QuoteNotFoundException.class, TransferNotFoundException.class})
    ProblemDetail notFound(RuntimeException exception) {
        return problem(HttpStatus.NOT_FOUND, exception);
    }

    @ExceptionHandler({
        InsufficientFundsException.class,
        CurrencyMismatchException.class,
        SameAccountException.class,
        PaymentDateNotAllowedException.class,
        MissingExchangeRateException.class,
        AmountTooSmallException.class,
        IdempotencyKeyReusedException.class
    })
    ProblemDetail refused(RuntimeException exception) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, exception);
    }

    // A person must look at it.
    @ExceptionHandler
    ProblemDetail bankDisagrees(BankEventRefusedException exception) {
        log.atError().addKeyValue("transfer_id", exception.getTransferId()).log("Refused a bank event: {}", exception.getMessage());
        return problem(HttpStatus.CONFLICT, exception);
    }

    // The bank sends the event again, and then it counts.
    @ExceptionHandler
    ProblemDetail bankIsTooEarly(BankEventTooEarlyException exception) {
        log.atWarn().addKeyValue("transfer_id", exception.getTransferId()).log("Refused a bank event: {}", exception.getMessage());
        return problem(HttpStatus.CONFLICT, exception);
    }

    @ExceptionHandler({QuoteExpiredException.class, RequestInProgressException.class, TransferFinishedException.class})
    ProblemDetail conflict(RuntimeException exception) {
        return problem(HttpStatus.CONFLICT, exception);
    }

    @ExceptionHandler(ExchangeRatesUnavailableException.class)
    ProblemDetail unavailable(ExchangeRatesUnavailableException exception) {
        log.error("No exchange rate for a quote", exception);
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE, "Exchange rates are not available now, try again later");
    }

    @ExceptionHandler
    ProblemDetail unavailable(LedgerUnavailableException exception) {
        log.warn("The ledger did not answer a customer", exception);
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE, "The account cannot be read now, try again later");
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        exception.getBody().setDetail(describe(exception.getAllErrors()));
        return super.handleMethodArgumentNotValid(exception, headers, status, request);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException exception, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        exception.getBody().setDetail(describe(exception.getAllErrors()));
        return super.handleHandlerMethodValidationException(exception, headers, status, request);
    }

    private static String describe(List<? extends MessageSourceResolvable> errors) {
        return errors.stream()
                .map(error -> error instanceof FieldError field
                        ? field.getField() + " " + field.getDefaultMessage()
                        : String.valueOf(error.getDefaultMessage()))
                .collect(Collectors.joining(", "));
    }

    private static ProblemDetail problem(HttpStatus status, RuntimeException exception) {
        return ProblemDetail.forStatusAndDetail(status, exception.getMessage());
    }
}
