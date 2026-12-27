package com.example.bankproxy.apis.payment;

import com.example.bankproxy.exception.DifferentPaymentException;
import com.example.bankproxy.exception.InvalidPaymentException;
import com.example.transfers.database.RefusedLogin;
import io.grpc.Status;
import java.sql.SQLException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.grpc.server.advice.GrpcAdvice;
import org.springframework.grpc.server.advice.GrpcExceptionHandler;

// Spring calls these only when they are public.
/** Tells the caller why a call failed. Only UNAVAILABLE is worth a repeat. */
@Slf4j
@GrpcAdvice
public class FailedCalls {

    // Only our own apps call this one, so a person must look at both of these.
    @GrpcExceptionHandler
    public Status invalid(InvalidPaymentException wrong) {
        log.error("Refused a call: {}", wrong.getMessage());
        return Status.INVALID_ARGUMENT.withDescription(wrong.getMessage());
    }

    @GrpcExceptionHandler
    public Status different(DifferentPaymentException wrong) {
        log.error("Refused a repeat: {}", wrong.getMessage());
        return Status.ALREADY_EXISTS.withDescription(wrong.getMessage());
    }

    @GrpcExceptionHandler({TransientDataAccessException.class, DataAccessResourceFailureException.class})
    public Status databaseDidNotAnswer(DataAccessException failed) {
        return withoutAnswer(failed);
    }

    @GrpcExceptionHandler
    public Status broken(Throwable failed) {
        // A transaction that got no connection to start with, or whose commit is not confirmed.
        if (!(failed instanceof DataAccessException) && failed.getCause() instanceof SQLException) {
            return withoutAnswer(failed);
        }
        return cannotHelp(failed);
    }

    private static Status withoutAnswer(Throwable failed) {
        if (RefusedLogin.caused(failed)) {
            return cannotHelp(failed);
        }
        log.warn("The database did not answer a call", failed);
        return Status.UNAVAILABLE.withDescription("The database did not answer");
    }

    private static Status cannotHelp(Throwable failed) {
        log.error("A call failed, and a repeat cannot help", failed);
        return Status.INTERNAL.withDescription("The call failed, and a repeat cannot help");
    }
}
