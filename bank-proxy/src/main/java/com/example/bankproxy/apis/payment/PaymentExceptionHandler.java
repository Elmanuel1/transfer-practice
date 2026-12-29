package com.example.bankproxy.apis.payment;

import com.example.bankproxy.exception.DifferentPaymentException;
import com.example.bankproxy.exception.ReturnNotFoundException;
import com.example.transfers.exception.InvalidRequestException;
import com.example.transfers.exception.TooManyDecimalsException;
import io.grpc.Status;
import lombok.extern.slf4j.Slf4j;
import org.springframework.grpc.server.advice.GrpcAdvice;
import org.springframework.grpc.server.advice.GrpcExceptionHandler;

// Spring calls these only when they are public.
/** The error that a caller gets for each exception. */
@Slf4j
@GrpcAdvice
public class PaymentExceptionHandler {

    @GrpcExceptionHandler({InvalidRequestException.class, TooManyDecimalsException.class})
    public Status invalid(RuntimeException wrong) {
        log.error("Refused a call: {}", wrong.getMessage());
        return Status.INVALID_ARGUMENT.withDescription(wrong.getMessage());
    }

    @GrpcExceptionHandler
    public Status different(DifferentPaymentException wrong) {
        log.error("Refused a repeat: {}", wrong.getMessage());
        return Status.ALREADY_EXISTS.withDescription(wrong.getMessage());
    }

    @GrpcExceptionHandler
    public Status missing(ReturnNotFoundException wrong) {
        log.error("Refused a call: {}", wrong.getMessage());
        return Status.NOT_FOUND.withDescription(wrong.getMessage());
    }

    // Mostly the database. A repeat is always safe, because a payment is saved only once.
    @GrpcExceptionHandler
    public Status failed(Throwable failed) {
        log.warn("A call failed", failed);
        return Status.UNAVAILABLE.withDescription("The call failed, try again");
    }
}
