package com.example.ledgerreader.apis.ledger;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.grpc.server.advice.GrpcAdvice;
import org.springframework.grpc.server.advice.GrpcExceptionHandler;
import org.springframework.resilience.InvocationRejectedException;

// Spring calls these only when they are public.
/** Tells the caller why a read failed. */
@Slf4j
@GrpcAdvice
public class FailedReads {

    @GrpcExceptionHandler
    public Status tooManyAtOnce(InvocationRejectedException refused) {
        log.warn("Refused a read of the posted balance, because too many run already");
        return Status.RESOURCE_EXHAUSTED.withDescription("Too many reads of the posted balance at a time");
    }

    @GrpcExceptionHandler({TransientDataAccessException.class, DataAccessResourceFailureException.class})
    public Status databaseDidNotAnswer(DataAccessException failed) {
        log.warn("The database did not answer a read", failed);
        return Status.UNAVAILABLE.withDescription("The database did not answer");
    }

    // A wrong request, or a caller that has gone.
    @GrpcExceptionHandler
    public Status hasStatus(StatusRuntimeException known) {
        return known.getStatus();
    }

    @GrpcExceptionHandler
    public Status broken(Throwable failed) {
        log.error("A read failed, and a repeat cannot help", failed);
        return Status.INTERNAL.withDescription("The read failed, and a repeat cannot help");
    }
}
