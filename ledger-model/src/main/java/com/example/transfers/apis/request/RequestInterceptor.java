package com.example.transfers.apis.request;

import com.example.transfers.exception.InvalidRequestException;
import com.google.protobuf.Message;
import io.grpc.ForwardingServerCallListener.SimpleForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import lombok.RequiredArgsConstructor;

/** Checks each request before its call. The exception handler of the app turns the exception into a status. */
@RequiredArgsConstructor
public final class RequestInterceptor implements ServerInterceptor {

    private final RequestValidator validator;

    @Override
    public <Q, A> ServerCall.Listener<Q> interceptCall(ServerCall<Q, A> call, Metadata headers, ServerCallHandler<Q, A> next) {
        return new SimpleForwardingServerCallListener<>(next.startCall(call, headers)) {
            @Override
            public void onMessage(Q request) {
                validator.findProblem((Message) request).ifPresent(problem -> {
                    throw new InvalidRequestException(problem);
                });
                super.onMessage(request);
            }
        };
    }
}
