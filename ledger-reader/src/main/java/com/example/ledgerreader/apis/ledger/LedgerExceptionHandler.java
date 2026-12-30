package com.example.ledgerreader.apis.ledger;

import com.example.transfers.exception.InvalidRequestException;
import io.grpc.Status;
import java.sql.SQLException;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.NestedExceptionUtils;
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
public class LedgerExceptionHandler {

    // The user, its password, its permissions or the database is wrong. The last one comes from the driver, such as when there
    // is no password.
    private static final Pattern REFUSED_LOGIN = Pattern.compile("28...|42501|3D000|08004");

    @GrpcExceptionHandler
    public Status tooManyAtOnce(InvocationRejectedException refused) {
        log.warn("Refused a read of the posted balance, because too many run already");
        return Status.RESOURCE_EXHAUSTED.withDescription("Too many reads of the posted balance at a time");
    }

    @GrpcExceptionHandler({TransientDataAccessException.class, DataAccessResourceFailureException.class})
    public Status databaseDidNotAnswer(DataAccessException failed) {
        if (NestedExceptionUtils.getMostSpecificCause(failed) instanceof SQLException cause
                && REFUSED_LOGIN.matcher(String.valueOf(cause.getSQLState())).matches()) {
            return broken(failed);
        }
        log.warn("The database did not answer a read", failed);
        return Status.UNAVAILABLE.withDescription("The database did not answer");
    }

    @GrpcExceptionHandler
    public Status invalid(InvalidRequestException wrong) {
        return Status.INVALID_ARGUMENT.withDescription(wrong.getMessage());
    }

    @GrpcExceptionHandler
    public Status broken(Throwable failed) {
        log.error("A read failed, and a repeat cannot help", failed);
        return Status.INTERNAL.withDescription("The read failed, and a repeat cannot help");
    }
}
