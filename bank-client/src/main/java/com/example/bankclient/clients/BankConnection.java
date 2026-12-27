package com.example.bankclient.clients;

import com.example.bank.generated.BankPaymentsGrpc.BankPaymentsBlockingStub;
import com.example.transfers.clients.ServiceBreaker;
import io.grpc.StatusRuntimeException;

/** The channel to the proxy of one bank, and what stops the calls when that proxy is down. */
public record BankConnection(BankPaymentsBlockingStub proxy, ServiceBreaker breaker) {

    /** A proxy that refuses a call is up. Any other status means that nobody knows what it did. */
    public static boolean gotNoAnswer(Throwable failed) {
        return failed instanceof StatusRuntimeException status
                && switch (status.getStatus().getCode()) {
                    case INVALID_ARGUMENT, ALREADY_EXISTS, NOT_FOUND -> false;
                    default -> true;
                };
    }
}
