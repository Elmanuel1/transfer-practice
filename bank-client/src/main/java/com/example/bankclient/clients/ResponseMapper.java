package com.example.bankclient.clients;

import com.example.bank.generated.CancellationStatus;
import com.example.bank.generated.FindResponse;
import com.example.bank.generated.FindReturnsResponse;
import com.example.bank.generated.Payment;
import com.example.bankclient.models.payment.CancelledBy;
import com.example.bankclient.models.payment.PaymentAnswer;
import com.example.bankclient.models.returnedpayment.ReturnedPayment;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

final class ResponseMapper {

    private ResponseMapper() {}

    static PaymentAnswer toAnswer(Payment payment) {
        return switch (payment.getStatus()) {
            case PAYMENT_STATUS_PENDING -> new PaymentAnswer.Pending();
            case PAYMENT_STATUS_IN_PROGRESS ->
                new PaymentAnswer.InProgress(
                        payment.getCancellation() == CancellationStatus.CANCELLATION_STATUS_REJECTED);
            case PAYMENT_STATUS_PAID -> new PaymentAnswer.Paid();
            case PAYMENT_STATUS_NOT_PAID -> new PaymentAnswer.NotPaid(textOf(payment.getReasonCode()));
            case PAYMENT_STATUS_CANCELLED ->
                new PaymentAnswer.Cancelled(
                        switch (payment.getCancelledBy()) {
                            case CANCELLED_BY_CUSTOMER -> CancelledBy.CUSTOMER;
                            case CANCELLED_BY_TIME_LIMIT -> CancelledBy.TIME_LIMIT;
                            case CANCELLED_BY_BANK_UNAVAILABLE -> CancelledBy.BANK_UNAVAILABLE;
                            case CANCELLED_BY_NOT_FOUND -> CancelledBy.NOT_FOUND;
                            case CANCELLED_BY_UNSPECIFIED, UNRECOGNIZED -> null;
                        });
            case PAYMENT_STATUS_MISSING -> new PaymentAnswer.Missing();
            // A status of a newer proxy is never taken for a final one.
            case PAYMENT_STATUS_UNSPECIFIED, UNRECOGNIZED ->
                new PaymentAnswer.NoAnswer(payment.getStatus().name());
        };
    }

    static Map<String, PaymentAnswer> toAnswers(List<String> paymentIds, FindResponse response) {
        Map<String, PaymentAnswer> answers = new HashMap<>();
        for (String id : paymentIds) {
            answers.put(id, new PaymentAnswer.NoAnswer("LEFT_OUT"));
        }
        for (Payment payment : response.getPaymentsList()) {
            answers.replace(payment.getPaymentId(), toAnswer(payment));
        }
        return answers;
    }

    static List<ReturnedPayment> toReturns(FindReturnsResponse response) {
        return response.getReturnsList().stream()
                .map(returned -> new ReturnedPayment(
                        returned.getPaymentId(),
                        new BigDecimal(returned.getAmount().getValue()),
                        Currency.valueOf(returned.getAmount().getCurrency()),
                        textOf(returned.getReasonCode()),
                        Instant.ofEpochSecond(
                                returned.getReceivedAt().getSeconds(),
                                returned.getReceivedAt().getNanos())))
                .toList();
    }

    private static @Nullable String textOf(String value) {
        return value.isEmpty() ? null : value;
    }
}
