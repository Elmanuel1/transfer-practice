package com.example.ledgerreader.apis.ledger;

import io.grpc.Status;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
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

    @GrpcExceptionHandler
    public Status databaseFailed(DataAccessException failed) {
        log.warn("The database did not answer a read", failed);
        return Status.UNAVAILABLE.withDescription("The database did not answer");
    }
}
