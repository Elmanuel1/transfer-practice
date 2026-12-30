package com.example.bankproxy.apis.message;

import com.example.bankproxy.exception.InvalidMessageException;
import com.example.bankproxy.exception.InvalidSignatureException;
import com.example.bankproxy.exception.MessageTooLargeException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** The bank gets only the status. Whoever else calls learns nothing from it. */
@Slf4j
@RestControllerAdvice
class MessageExceptionHandler {

    @ExceptionHandler
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    void unsigned(InvalidSignatureException wrong) {
        log.warn("Refused a message: {}", wrong.getMessage());
    }

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONTENT_TOO_LARGE)
    void tooLarge(MessageTooLargeException wrong) {
        log.warn("Refused a message: {}", wrong.getMessage());
    }

    // The bank signed it, so a person has to look.
    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    void invalid(InvalidMessageException wrong) {
        Throwable cause = wrong.getCause();
        log.error("Refused a message: {}. Cause: {}", wrong.getMessage(), cause == null ? "none" : cause.getClass().getSimpleName());
    }

    // Mostly the database. The bank sends the message again.
    @ExceptionHandler
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void notSaved(RuntimeException failed) {
        log.warn("A message is not saved", failed);
    }
}
