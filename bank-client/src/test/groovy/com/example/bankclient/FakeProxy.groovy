package com.example.bankclient

import com.example.bank.generated.*
import com.google.protobuf.Message
import io.grpc.Server
import io.grpc.Status
import io.grpc.netty.NettyServerBuilder
import io.grpc.stub.StreamObserver

import java.time.Duration
import java.util.concurrent.TimeUnit

/** The proxy of one bank. It answers with whatever the test says. */
class FakeProxy implements AutoCloseable {

    final List<Message> received = [].asSynchronized()
    volatile Message answer
    volatile Status failure
    volatile Duration delay = Duration.ZERO

    private final Server server = NettyServerBuilder.forAddress(new InetSocketAddress('127.0.0.1', 0))
            .permitKeepAliveTime(5, TimeUnit.SECONDS)
            .permitKeepAliveWithoutCalls(true)
            .addService(new BankPaymentsGrpc.BankPaymentsImplBase() {
                @Override
                void send(SendRequest request, StreamObserver<SendResponse> caller) {
                    reply(request, caller)
                }

                @Override
                void cancel(CancelRequest request, StreamObserver<CancelResponse> caller) {
                    reply(request, caller)
                }

                @Override
                void requestCancellation(RequestCancellationRequest request, StreamObserver<RequestCancellationResponse> caller) {
                    reply(request, caller)
                }

                @Override
                void find(FindRequest request, StreamObserver<FindResponse> caller) {
                    reply(request, caller)
                }

                @Override
                void findReturns(FindReturnsRequest request, StreamObserver<FindReturnsResponse> caller) {
                    reply(request, caller)
                }

                @Override
                void confirmReturn(ConfirmReturnRequest request, StreamObserver<ConfirmReturnResponse> caller) {
                    reply(request, caller)
                }
            })
            .build()
            .start()

    String getTarget() {
        "static://127.0.0.1:$server.port"
    }

    void reset() {
        received.clear()
        failure = null
        delay = Duration.ZERO
        answer = SendResponse.newBuilder().setPayment(Payment.newBuilder().setStatus(PaymentStatus.PAYMENT_STATUS_PENDING)).build()
    }

    private void reply(Message request, StreamObserver caller) {
        received << request
        sleep(delay.toMillis())
        if (failure != null) {
            caller.onError(failure.asRuntimeException())
            return
        }
        caller.onNext(answer)
        caller.onCompleted()
    }

    @Override
    void close() {
        server.shutdownNow()
    }
}
