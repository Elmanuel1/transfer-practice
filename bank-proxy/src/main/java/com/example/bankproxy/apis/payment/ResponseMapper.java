package com.example.bankproxy.apis.payment;

import com.example.bank.generated.CancelResponse;
import com.example.bank.generated.CancellationStatus;
import com.example.bank.generated.CancelledBy;
import com.example.bank.generated.FindResponse;
import com.example.bank.generated.FindReturnsResponse;
import com.example.bank.generated.Money;
import com.example.bank.generated.PaymentStatus;
import com.example.bank.generated.RequestCancellationResponse;
import com.example.bank.generated.Return;
import com.example.bank.generated.SendResponse;
import com.example.bankproxy.models.payment.CancellationRequest;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.returnedpayment.ReturnedPayment;
import com.google.protobuf.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

final class ResponseMapper {

    private ResponseMapper() {}

    static SendResponse toSendResponse(Payment payment) {
        return SendResponse.newBuilder().setPayment(toResponse(payment)).build();
    }

    static CancelResponse toCancelResponse(Payment payment) {
        return CancelResponse.newBuilder().setPayment(toResponse(payment)).build();
    }

    static RequestCancellationResponse toRequestCancellationResponse(Payment payment) {
        return RequestCancellationResponse.newBuilder()
                .setPayment(toResponse(payment))
                .build();
    }

    static FindResponse toFindResponse(List<PaymentId> ids, List<Payment> found) {
        Map<PaymentId, Payment> payments =
                found.stream().collect(Collectors.toMap(payment -> payment.order().id(), Function.identity()));
        FindResponse.Builder response = FindResponse.newBuilder();
        for (PaymentId id : ids) {
            Payment payment = payments.get(id);
            response.addPayments(
                    payment == null
                            ? com.example.bank.generated.Payment.newBuilder()
                                    .setPaymentId(id.value())
                                    .setStatus(PaymentStatus.PAYMENT_STATUS_MISSING)
                            : toResponse(payment));
        }
        return response.build();
    }

    static FindReturnsResponse toFindReturnsResponse(List<ReturnedPayment> found) {
        FindReturnsResponse.Builder response = FindReturnsResponse.newBuilder();
        for (ReturnedPayment returned : found) {
            Return.Builder next = response.addReturnsBuilder()
                    .setPaymentId(returned.paymentId().value())
                    .setAmount(Money.newBuilder()
                            .setValue(returned.amount().toPlainString())
                            .setCurrency(returned.currency().name()))
                    .setReceivedAt(Timestamp.newBuilder()
                            .setSeconds(returned.receivedAt().getEpochSecond())
                            .setNanos(returned.receivedAt().getNano()));
            if (returned.reasonCode() != null) {
                next.setReasonCode(returned.reasonCode());
            }
        }
        return response.build();
    }

    private static com.example.bank.generated.Payment.Builder toResponse(Payment payment) {
        com.example.bank.generated.Payment.Builder response = com.example.bank.generated.Payment.newBuilder()
                .setPaymentId(payment.order().id().value())
                .setStatus(
                        switch (payment.status()) {
                            case PENDING -> PaymentStatus.PAYMENT_STATUS_PENDING;
                            case IN_PROGRESS -> PaymentStatus.PAYMENT_STATUS_IN_PROGRESS;
                            case PAID -> PaymentStatus.PAYMENT_STATUS_PAID;
                            case NOT_PAID, FAILED -> PaymentStatus.PAYMENT_STATUS_NOT_PAID;
                            case CANCELLED -> PaymentStatus.PAYMENT_STATUS_CANCELLED;
                        });
        if (payment instanceof Payment.NotPaid(var _, String reasonCode, var _) && reasonCode != null) {
            response.setReasonCode(reasonCode);
        }
        if (payment instanceof Payment.Cancelled cancelled) {
            response.setCancelledBy(
                    switch (cancelled.cancelledBy()) {
                        case CUSTOMER -> CancelledBy.CANCELLED_BY_CUSTOMER;
                        case TIME_LIMIT -> CancelledBy.CANCELLED_BY_TIME_LIMIT;
                        case BANK_UNAVAILABLE -> CancelledBy.CANCELLED_BY_BANK_UNAVAILABLE;
                        case NOT_FOUND -> CancelledBy.CANCELLED_BY_NOT_FOUND;
                    });
        }
        CancellationRequest cancellation = payment.cancellation();
        if (cancellation != null) {
            response.setCancellation(
                    switch (cancellation.state().status()) {
                        case PENDING -> CancellationStatus.CANCELLATION_STATUS_PENDING;
                        case ACCEPTED -> CancellationStatus.CANCELLATION_STATUS_ACCEPTED;
                        case REJECTED -> CancellationStatus.CANCELLATION_STATUS_REJECTED;
                    });
        }
        return response;
    }
}
