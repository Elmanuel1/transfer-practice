package com.example.transfers.exception;

import java.time.LocalDate;

public class PaymentDateNotAllowedException extends RuntimeException {

    public PaymentDateNotAllowedException(LocalDate date, LocalDate first, LocalDate last) {
        super("Payment date %s is not between %s and %s".formatted(date, first, last));
    }
}
