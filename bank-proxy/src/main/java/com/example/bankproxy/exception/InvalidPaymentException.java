package com.example.bankproxy.exception;

/** The value is left out, because it can be a name or an account number. */
public class InvalidPaymentException extends RuntimeException {

    public enum Field {
        PAYMENT_ID,
        PAYMENT_IDS,
        AMOUNT,
        CURRENCY,
        SENDER_ACCOUNT_ID,
        SENDER_NAME,
        SENDER_STREET,
        SENDER_POSTCODE,
        SENDER_TOWN,
        SENDER_COUNTRY,
        RECEIVER_NAME,
        RECEIVER_BANK,
        RECEIVER_ACCOUNT_NUMBER,
        MESSAGE
    }

    public InvalidPaymentException(Field field) {
        super("The %s is missing or not valid".formatted(field));
    }
}
