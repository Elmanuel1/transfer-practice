package com.example.bankproxy.apis.payment;

import com.example.bank.generated.BankPaymentsGrpc;
import com.example.bankproxy.config.BankProxyProperties;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.stereotype.Component;

/** Refuses a call for another bank. Without it, a wrong address could make two banks pay the same transfer. */
@Slf4j
@Component
@GlobalServerInterceptor
// Before the check of the request, which would close a refused call a second time.
@Order(10)
@RequiredArgsConstructor
class BankNameInterceptor implements ServerInterceptor {

    // The same name is in bank.proto.
    private static final Metadata.Key<String> BANK = Metadata.Key.of("bank", Metadata.ASCII_STRING_MARSHALLER);

    private final BankProxyProperties properties;

    @Override
    public <Q, A> ServerCall.Listener<Q> interceptCall(ServerCall<Q, A> call, Metadata headers, ServerCallHandler<Q, A> next) {
        String named = headers.get(BANK);
        // A health check is for the app, and not for a bank.
        if (properties.bank().equals(named) || !BankPaymentsGrpc.SERVICE_NAME.equals(call.getMethodDescriptor().getServiceName())) {
            return next.startCall(call, headers);
        }
        log.error("Refused a call for the bank {}, because this is the proxy of {}. The address in the app that calls is wrong, or that app is too old", named, properties.bank());
        call.close(Status.INVALID_ARGUMENT.withDescription("This is the proxy of the bank " + properties.bank()), new Metadata());
        return new ServerCall.Listener<>() {};
    }
}
