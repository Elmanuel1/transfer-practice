package com.example.bankproxy.apis.payment;

import com.example.bank.generated.BankPaymentsGrpc;
import com.example.bank.generated.CancelRequest;
import com.example.bank.generated.CancelResponse;
import com.example.bank.generated.FindRequest;
import com.example.bank.generated.FindResponse;
import com.example.bank.generated.RequestCancellationRequest;
import com.example.bank.generated.RequestCancellationResponse;
import com.example.bank.generated.SendRequest;
import com.example.bank.generated.SendResponse;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.services.payment.PaymentService;
import io.grpc.stub.StreamObserver;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
class PaymentController extends BankPaymentsGrpc.BankPaymentsImplBase {

    private final PaymentService payments;
    private final PaymentWorker worker;

    @Override
    public void send(SendRequest request, StreamObserver<SendResponse> response) {
        response.onNext(ResponseMapper.toSendResponse(payments.save(RequestMapper.toOrder(request))));
        response.onCompleted();
        worker.send();
    }

    @Override
    public void cancel(CancelRequest request, StreamObserver<CancelResponse> response) {
        response.onNext(ResponseMapper.toCancelResponse(payments.cancelUnsent(RequestMapper.toOrder(request))));
        response.onCompleted();
        worker.ask();
    }

    @Override
    public void requestCancellation(
            RequestCancellationRequest request, StreamObserver<RequestCancellationResponse> response) {
        response.onNext(ResponseMapper.toRequestCancellationResponse(
                payments.requestCancellation(RequestMapper.toOrder(request))));
        response.onCompleted();
        worker.ask();
    }

    @Override
    public void find(FindRequest request, StreamObserver<FindResponse> response) {
        List<PaymentId> ids = RequestMapper.toIds(request);
        response.onNext(ResponseMapper.toFindResponse(ids, payments.findAll(ids)));
        response.onCompleted();
    }
}
